"""Evaluate Mr. Buzz's retrieval (the RAG retrieval half) with LangChain, FAISS and LangGraph.

The corpus, chunking and routing rules are ported from the Java code (KnowledgeIndex, Ranking,
AssistantService.talk) so the numbers describe what the app does. Keep them in step with it.
Run from anywhere:  python evaluate.py
"""
import json
import math
import re
from collections import Counter, defaultdict
from pathlib import Path
from typing import TypedDict

from langchain_community.vectorstores import FAISS
from langchain_community.vectorstores.utils import DistanceStrategy
from langchain_core.documents import Document
from langchain_huggingface import HuggingFaceEmbeddings
from langgraph.graph import END, START, StateGraph

ROOT = Path(__file__).resolve().parents[2]
CATALOG_DIR = ROOT / "src/main/resources/assistant"
QUESTIONS_DIR = ROOT / "src/test/resources/assistant"
QUESTION_FILES = ["routing-questions.txt", "routing-holdout.txt"]
FLOOR = 0.35          # assistant.retrieval.min-score
RETRIEVED = 6         # AssistantService.RETRIEVED
OFFER_FROM, SHOW_FROM, CERTAIN, CLEARLY_AHEAD, SUITS, NEARLY_AS_GOOD, OFFERED = .45, .5, .65, .1, .08, .05, 3
ADDS = {"ACTION", "FORM"}

FIGURES = re.compile(r"\b(how (much|many)|which|who (owes|should)|do (i|we) have|are (there|any)|is anything|anything|any"
                     r"|what (stock|products?|items?|goods)|today'?s|this (week|month|year)|right now)\b", re.I)
HOW = re.compile(r"^\W*(how|where|can i|can we)\b", re.I)
DOING = re.compile(r"^\W*(?:(?:please|pls|can you|could you|help me|let'?s|i wanna|i(?: would|'d)? ?(?:want|need|like)(?: to)?)\s+)*"
                   r"(add|create|register|log|record|save|put in|order|buy|prepare|enter|new (product|item|customer"
                   r"|shop|supplier|vendor|expense))\b|\b(add|save|register) (their|these|the|his|her) details\b", re.I)
ASKING_HOW = re.compile(r"^\s*(how|where|what|why|when|who|explain|can you explain|show me how)\b", re.I)
GREETING = re.compile(r"^\W*(hi|hello|hey|good (morning|afternoon|evening|night)|thanks|thank you|how are you)"
                      r"( there| buzz| mr\.? buzz)?\W*$", re.I)
ABOUT_BUZZ = re.compile(r"^\W*(who are you|what are you|what can you do|help)\W*$", re.I)
COMPOSING = re.compile(r"^\s*(please |can you |could you )?(help me (write|draft)|write (me )?(a|an)\b|draft\b(?! a purchase)|"
                       r"compose\b|translate\b|suggest\b|give me (some |an? )?(tips?|ideas?)|tell me (a |an |some)"
                       r"(joke|story|thing)|explain .*\b(means?|simply)\b|what (do you think|does .* mean))", re.I)


# ---------- corpus ----------

def load_catalog():
    entries = {}
    for name, kind in [("pages", "PAGE"), ("answers", "DATA"), ("actions", "ACTION"), ("forms", "FORM")]:
        for e in json.loads((CATALOG_DIR / f"{name}.json").read_text()):
            entries[e["id"]] = {"id": e["id"], "type": kind, "title": e["title"], "summary": e["summary"],
                                "keywords": e.get("keywords") or [], "about": e.get("about") or [],
                                "related": e.get("related") or [], "steps": [], "note": None}
    for path in sorted((CATALOG_DIR / "guides").glob("*.md")):
        lines = [line.strip() for line in path.read_text().splitlines()]
        end = lines[1:].index("---")
        head = dict((k.strip(), v.strip()) for k, v in (l.split(":", 1) for l in lines[1:end + 1] if ":" in l))
        steps, notes = [], []
        for line in lines[end + 2:]:
            m = re.match(r"^\d+\.\s+(.+)$", line)
            if m:
                steps.append(m.group(1))
            elif line:
                notes.append(line)
        split = lambda value, sep: [s.strip() for s in value.split(sep) if s.strip()]
        entries[head["id"]] = {"id": head["id"], "type": "GUIDE", "title": head["title"], "summary": head["summary"],
                               "keywords": split(head.get("keywords", ""), ","), "about": split(head.get("about", ""), ";"),
                               "related": split(head.get("related", ""), ","), "steps": steps,
                               "note": " ".join(notes) or None}
    return entries


def chunks(entry, full=True):
    """KnowledgeIndex.chunks; full=False keeps only title and summary (ablation)."""
    title = entry["title"]
    out = [f"{title}. {entry['summary']}"]
    if full:
        out += [f"{k} - {title}" for k in entry["keywords"]] + entry["about"]
        if entry["steps"]:
            out.append(f"{title}. " + " ".join(entry["steps"]).replace("**", ""))
        if entry["note"]:
            out.append(f"{title}. " + entry["note"].replace("**", ""))
    return out


# ---------- retrievers: question -> [(entry id, score)] best first, one per entry ----------

def dense_retriever(entries, embeddings, full=True):
    docs = [Document(page_content=t, metadata={"id": e["id"]}) for e in entries.values() for t in chunks(e, full)]
    store = FAISS.from_documents(docs, embeddings, distance_strategy=DistanceStrategy.MAX_INNER_PRODUCT)

    def search(question):
        best = {}
        for doc, score in store.similarity_search_with_score(question, k=len(docs)):
            best.setdefault(doc.metadata["id"], float(score))   # vectors are normalised: inner product = cosine
        return list(best.items())

    return search, len(docs)


def bm25_retriever(entries):
    words = lambda s: re.findall(r"[a-z0-9]+", s.lower())
    docs = {i: Counter(words(" ".join(chunks(e)))) for i, e in entries.items()}
    average = sum(sum(c.values()) for c in docs.values()) / len(docs)
    df = Counter(w for c in docs.values() for w in c)

    def search(question):
        scores = {}
        for i, c in docs.items():
            length = sum(c.values())
            scores[i] = sum(math.log(1 + (len(docs) - df[w] + .5) / (df[w] + .5)) * c[w] * 2.5
                            / (c[w] + 1.5 * (.25 + .75 * length / average)) for w in set(words(question)) if c[w])
        return sorted(((i, s) for i, s in scores.items() if s > 0), key=lambda x: -x[1])

    return search


def hybrid_retriever(*searches):
    def search(question):
        fused = defaultdict(float)
        for s in searches:
            for rank, (i, _) in enumerate(s(question)):
                fused[i] += 1 / (60 + rank + 1)                 # reciprocal rank fusion
        return sorted(fused.items(), key=lambda x: -x[1])

    return search


# ---------- the routing graph ----------

class State(TypedDict, total=False):
    question: str
    expected: list
    hits: list
    shown: str
    offered: list
    verdict: str


def intent(message):
    if DOING.search(message):
        return "DOING"
    if FIGURES.search(message):
        return "FIGURES"
    return "HOW" if HOW.search(message) else "OTHER"


def build_graph(entries, search):
    def guard(state):
        q = state["question"]
        return {"hits": [], "shown": None, "offered": []} if (
            ABOUT_BUZZ.search(q) or GREETING.search(q) or COMPOSING.search(q)) else {}

    def retrieve(state):
        q = state["question"]
        asking = bool(ASKING_HOW.search(q))
        hits = [(i, s) for i, s in search(q) if s >= FLOOR][:RETRIEVED]
        return {"hits": [(i, s) for i, s in hits if not (asking and entries[i]["type"] in ADDS)]}

    def decide(state):
        hits, q = state["hits"], state["question"]
        if not hits:
            return {"shown": None, "offered": []}
        kind = intent(q)
        suits = lambda e: {"FIGURES": e["type"] == "DATA", "HOW": e["type"] == "GUIDE",
                           "DOING": e["type"] in ADDS}.get(kind, False)
        weight = lambda h: h[1] + (SUITS if suits(entries[h[0]]) else 0)
        ranked = sorted(hits, key=lambda h: -weight(h))
        best_id, best_score = ranked[0]
        best = entries[best_id]

        top = best
        if best["type"] == "PAGE":      # a page's live figures or its guide say more
            data = [entries[i] for i, s in ranked if s >= best_score - NEARLY_AS_GOOD
                    and entries[i]["type"] == "DATA" and best_id in entries[i]["related"]]
            guides = [entries[i] for i, _ in ranked if entries[i]["type"] == "GUIDE" and i in best["related"]]
            top = (data or guides or [best])[0]

        rivals = [h for h in ranked[1:] if h[0] not in best["related"] and best_id not in entries[h[0]]["related"]]
        ahead = not rivals or weight(ranked[0]) - weight(rivals[0]) >= CLEARLY_AHEAD
        if best["type"] in ADDS:
            if kind == "DOING":
                return {"shown": top["id"], "offered": []}
        elif best_score >= CERTAIN or (best_score >= SHOW_FROM and (suits(best) or ahead)):
            return {"shown": top["id"], "offered": []}
        if best_score < OFFER_FROM:
            return {"shown": None, "offered": []}
        chosen = []
        for i, _ in ranked:
            e = entries[i]
            repeats = any(entries[o]["title"].lower() == e["title"].lower()
                          or (e["type"] == "PAGE" and i in entries[o]["related"]) for o in chosen)
            if not repeats and len(chosen) < OFFERED:
                chosen.append(i)
        return {"shown": None, "offered": chosen}

    def grade(state):
        expected, shown, offered = state["expected"], state.get("shown"), state.get("offered") or []
        if offered:
            verdict = "asked" if "none" in expected else "offered" if set(offered) & set(expected) else "missed"
        elif "none" in expected:
            verdict = "taken" if shown else "kept"
        else:
            verdict = "right" if shown in expected else "wrong" if shown else "missed"
        return {"verdict": verdict}

    graph = StateGraph(State)
    for name, node in [("guard", guard), ("retrieve", retrieve), ("decide", decide), ("grade", grade)]:
        graph.add_node(name, node)
    graph.add_edge(START, "guard")
    graph.add_conditional_edges("guard", lambda s: "grade" if "hits" in s else "retrieve", ["grade", "retrieve"])
    graph.add_edge("retrieve", "decide")
    graph.add_edge("decide", "grade")
    graph.add_edge("grade", END)
    return graph.compile()


# ---------- measurement ----------

def load_questions(name, entries):
    rows = []
    for line in (QUESTIONS_DIR / name).read_text().splitlines():
        if "|" not in line or line.startswith("#"):
            continue
        question, group, expected = [p.strip() for p in line.split("|")]
        expected = expected.split(",")
        unknown = [i for i in expected if i != "none" and i not in entries]
        assert not unknown, f"{name}: unknown ids {unknown}"
        rows.append({"question": question, "group": group, "expected": expected})
    return rows


def retrieval_metrics(search, rows):
    admin = [r for r in rows if r["expected"] != ["none"]]
    ranks = []
    for r in admin:
        ids = [i for i, _ in search(r["question"])]
        ranks.append(next((n + 1 for n, i in enumerate(ids) if i in r["expected"]), None))
    at = lambda k: sum(1 for x in ranks if x and x <= k)
    return {"n": len(admin), "hit@1": at(1), "hit@4": at(4), "mrr": sum(1 / x for x in ranks if x) / len(admin)}


def main():
    entries = load_catalog()
    embeddings = HuggingFaceEmbeddings(model_name="sentence-transformers/all-MiniLM-L6-v2",
                                       encode_kwargs={"normalize_embeddings": True})
    dense, size = dense_retriever(entries, embeddings)
    brief, brief_size = dense_retriever(entries, embeddings, full=False)
    bm25 = bm25_retriever(entries)
    print(f"Corpus: {len(entries)} entries ({dict(Counter(e['type'] for e in entries.values()))}), "
          f"{size} chunks; title+summary only: {brief_size} chunks\n")

    questions = {name: load_questions(name, entries) for name in QUESTION_FILES}
    variants = {"dense, all chunks (the app)": dense, "dense, title+summary only": brief,
                "BM25 keyword only": bm25, "hybrid dense+BM25 (RRF)": hybrid_retriever(dense, bm25)}
    print("RETRIEVAL (admin questions only, no cut-off)")
    for name, rows in questions.items():
        print(f"  {name}")
        for label, search in variants.items():
            m = retrieval_metrics(search, rows)
            print(f"    {label:30} hit@1 {m['hit@1']:>2}/{m['n']}  hit@4 {m['hit@4']:>2}/{m['n']}  MRR {m['mrr']:.3f}")

    graph = build_graph(entries, dense)
    print("\nROUTING (what the user sees)")
    for name, rows in questions.items():
        results = [graph.invoke(dict(r)) | {"group": r["group"]} for r in rows]
        total = Counter(r["verdict"] for r in results)
        admin = sum(1 for r in results if r["expected"] != ["none"])
        print(f"  {name}: right {total['right']}/{admin}, offered {total['offered']}, wrong {total['wrong']}, "
              f"missed {total['missed']}; chat taken over {total['taken']}, asked {total['asked']}, kept {total['kept']}")
        groups = defaultdict(Counter)
        for r in results:
            groups[r["group"]][r["verdict"]] += 1
        for group, c in sorted(groups.items()):
            print(f"      {group:6} {dict(c)}")
        for r in results:
            if r["verdict"] in ("wrong", "missed", "taken"):
                got = r.get("shown") or r.get("offered") or "chat"
                top = [(i, round(s, 2)) for i, s in dense(r["question"])[:2]]
                print(f"      {r['verdict']:6} '{r['question']}' -> {got}; want {r['expected']}; nearest {top}")


if __name__ == "__main__":
    main()
