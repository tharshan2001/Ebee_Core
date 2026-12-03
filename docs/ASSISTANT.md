# Mr. Buzz (admin assistant)

A chat: ask anything, or say what you want to do. It asks for missing details, shows exactly what it will do,
and acts only when you approve.

## How a message is handled

Conversation is the normal case; Ebee's own pages, figures and tasks step in when a message is clearly about them.

```
task in progress?  -> cancel | question (answered, task waits) | correction | answer to the open question
task cancelled?    -> "continue" picks it up; anything else is handled as below, and it stays within reach
otherwise          -> "who are you", "what can you do": a fixed answer
                   -> greeting, or asking for writing, translation or tips: the model talks
                   -> order or phone number: direct lookup
                   -> search by meaning (all-MiniLM-L6-v2, in memory) over pages, guides, live answers, tasks
                        best match scores 0.5 or more, or an "add ..." request that finds a task:
                          guide/page  -> shown, the model words an answer from it
                          live answer -> read through existing services; figures never go to the model
                          task        -> conversation starts
                        looser or no match:
                          "and ...", "what about ..." after a question about figures -> those figures again
                          anything else -> the model talks freely, labelled "not from Ebee"
```

| Part | Where |
|---|---|
| HTTP, ADMIN only | `controller/AssistantController`, `AssistantActionController` |
| Streaming | `POST /api/assistant/chat/stream`: one JSON object a line, `{"text": ...}` (the reply so far) then `{"reply": ...}` |
| Routing a message | `service/AssistantService` |
| Collecting values and corrections | `service/TaskConversation`, `service/ValueExtractor` |
| Tasks | `actions.json`, `service/task/*` |
| Preview, approve, reject | `service/ActionService`, table `assistant_actions` |
| Live answers | `answers.json`, `service/LiveAnswers`, `service/live/*` |
| Search and model | `service/KnowledgeIndex`, `OnnxEmbeddingModel`, `AnswerWriter` |
| Model instructions | `prompts/guidelines.md` (from a passage), `prompts/chat.md` (free talk) |

## Tasks

Today: add a supplier, add an expense, add a product, add a customer (creating one sends them the usual welcome message), prepare a purchase
order (order only: nothing received or paid).

- The task travels with the browser, so every value is checked again before a preview and before execution.
- Cancelling drops the preview but keeps the values. "continue", also with a value ("continue, city is
  Mannar"), resumes until another task starts, a second cancel, or the chat is cleared.
- Only the admin who prepared an action can approve it, once, within 15 minutes, and only if it still comes
  to what was shown. A newer preview replaces the older one.
- The 0.6B model may suggest values from the opening message. A suggestion is kept only if the user typed it
  word for word. Questions and corrections are handled by code, so unusual phrasing may need rewording.
- To add a task: an entry in `actions.json` and a `ChatTask` component with the same id.

## Free talk and memory

The browser sends back up to 12 earlier lines: what the user typed, and the model's own free talk. Answers read
from Ebee are not sent. The model is given the last three whole exchanges, each line cut to 500 characters. A
reply may be 1500 characters and take up to 60 seconds. While it streams, reasoning tags and links are held back.

## Limits

The model is small. Free talk is often wrong and is labelled. The conversation is lost when the app reloads.

## Setup

1. Put `model.onnx` and `tokenizer.json` for all-MiniLM-L6-v2 in one folder. They come from the Spring AI
   repository, tag `v1.1.8`, folder `models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2`.
   `model.onnx` SHA-256: `e3dde332c13808c718680e7bf74a574e7e5d06f55bd6e1527e51509dcb8206f3`.
   GitHub stores `model.onnx` in LFS: use git-lfs or the LFS download URL, not `raw.githubusercontent.com`
   (that returns a pointer file).
2. In `.env`:

```
APP_ASSISTANT_ENABLED=true
ASSISTANT_EMBEDDING_DIR=/path/to/all-MiniLM-L6-v2
ASSISTANT_MIN_SCORE=0.35
SPRING_AI_CHAT_MODEL=openai
MYLLM_BASE_URL=https://host/llm
MYLLM_API_KEY=
MYLLM_MODEL=qwen3-0.6b
```

Never commit the key. MyLLM keys expire.

### Production

The runtime image is glibc-based, so the ONNX embedding libraries load. With Docker, put the two model files
under `models/assistant/`; `docker-compose.yml` mounts that folder at `/models/assistant` and sets
`ASSISTANT_EMBEDDING_DIR` to it. Inside the server network set `MYLLM_BASE_URL=http://myllm-api:8080` and
provide `MYLLM_API_KEY`. Allow extra memory for the embedding model. If the model files or native libraries
are missing, search turns off and the rest of Ebee still works.

## Guidelines for AI behaviour

The model's own rules are in `prompts/guidelines.md`. Keep them short: the model has a 2048-token window.
Rules the **code** must enforce, because a small model cannot be relied on:

- Permissions and visibility are decided in Java before anything reaches the model.
- Only the retrieved guide and the user's question are sent for a guide; free talk sends the question and the
  earlier lines above. No business records or user details are added; whatever the user types, including a name
  or number, is part of what is sent.
- Questions are not logged.
- The model's text is plain text. It is never run, rendered as HTML, or used to choose a link or action.
- Answers worded from a guide are dropped if they have new numbers, links or mostly unsupported words. This
  check is rough: always show the written guide beside the answer. Free talk cannot be checked; only links are
  refused.
- At most 8 model calls a minute (MyLLM allows 10 per key), no retries.
- Anything that changes data needs a separate design with a preview and an explicit approval. Never a tool
  the model can call by itself.

## Guidelines for writing knowledge

- A guide has `id`, `title`, `route`, `summary`, `keywords`, `about`, `related`, then numbered steps.
- Use the button names on screen, in `**bold**`. Change the guide in the same piece of work as the screen.
- `about` is how a person would describe the need, separated by `;`. It is searched, never shown.
- A new admin page gets an entry in `pages.json` and at least one guide in its `related` list, so every screen
  can answer "how do I…" without falling back to free chat.

## Checking retrieval

```
ASSISTANT_EMBEDDING_DIR=/path/to/all-MiniLM-L6-v2 ./mvnw test -Dtest=RetrievalQualityTest
```

CI downloads the model files and runs it. Measured on 3 Dec 2026, after adding a page and guide for every
admin screen:

| Questions | Right entry first | In the first three |
|---|---|---|
| `retrieval-questions.txt` (the content was tuned against these) | 92/92 | 92/92 |
| 14 questions written beforehand and not tuned against | 9/14 | 12/14 |

The second row is the realistic one.

After live answers were added, the answer actually shown was right for 38/38 questions in
`retrieval-questions.txt`, again tuned against, and all 4 unrelated questions were refused. The untuned set has
been looked at since, so write new questions before trusting a fresh figure.
