# Mr. Buzz retrieval: evaluation and plan (3 December 2026)

## How it works today
Pages, guides, live answers and tasks (about 100 entries) are embedded with all-MiniLM-L6-v2 and held in memory.
The best match is shown if it scores 0.5 or more; otherwise the 0.6B model talks freely. Only guides are reworded
by the model. Figures are read by code.

## Measured
61 new questions (now `src/test/resources/assistant/routing-questions.txt`, English ones), written before running them,
sent through the real routing code with the real embedding model. Live data, tasks and the chat model were stubbed.

| Questions | Right | Wrong entry | Fell to free chat |
|---|---|---|---|
| English how-to (20) | 12 | 4 | 4 |
| Short or misspelt (6) | 4 | 1 | 1 |
| Asking for figures (8) | 2 | 5 | 1 |
| Asking to do a task (5) | 2 | 1 | 2 |
| Sinhala, Tamil, Singlish (6) | 0 | 0 | 6 |
| **Admin English total (39)** | **20** | **11** | **8** |

Ordinary chat (16): 11 stayed chat, 5 were taken over by a page, guide or task
("suggest a name for a new product" started Add product).

- **Ranking is the weak point.** Ignoring the 0.5 cut-off, the right entry was in the first four for 36 of 39
  admin questions, but first for only 21.
- **No cut-off fixes it.** From 0.35 to 0.6, right answers go 20 to 14 and chat takeovers 8 to 2 (of 16).
- **Keyword + meaning search was prototyped** offline and gained at most 1 question, with no fewer takeovers.
- **The existing test overstates quality.** `retrieval-questions.txt` still scores 92/92, but the content was tuned
  on it and `RetrievalQualityTest` uses the 0.35 floor and never exercises the 0.5 routing rule.

### Model wording of guides
Ten how-to questions, each given the correct guide, sent to the hosted model; judged by hand.

- 7 passed the code's check, 3 were dropped (two said NOT_FOUND although the guide answered the question, one
  repeated the steps).
- IP whitelist answer was **wrong and unsafe**: "add the IP addresses of the unknown networks to the IP Whitelist",
  which would allow them. It passed the check.
- The live tracking answer garbled a step. The rest were correct but mostly repeat the steps shown below them.
- Adding `/no_think` to `guidelines.md` changed no verdict.

## Plan

English only (decided 3 December 2026); Sinhala and Tamil are out of scope.

| Step | Change | State |
|---|---|---|
| 1. Measure honestly | `RoutingQualityTest` with a tuned and a held-out set | Done |
| 2. Stop rewording guides | Written summary and steps only | Done |
| 3. Offer choices when unsure | Up to three "Did you mean" buttons plus chat | Done: 36 of 39 right or offered |
| 4. Pick by intent | Kind of question counts; more phrasings | Done: 29 of 39 right (goal 32), 2 chats taken (goal 1) |
| 5. Learn from misses | A "not what I meant" button that stores the question. Only questions marked this way are stored, without the user | Done |

Current figures are in `ASSISTANT.md`. The figures above in "Measured" are from before these changes.

## Limits of this evaluation
One author wrote the 61 questions and the groups are small. Once content is tuned on them they stop being a fair
test. Free-chat quality was not scored.
