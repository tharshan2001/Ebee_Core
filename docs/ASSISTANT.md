# Mr. Buzz (admin assistant)

A chat: ask anything, or say what you want to do. It asks for missing details, shows exactly what it will do,
and acts only when you approve.

## How a message is handled

```
task in progress?  -> cancel | question (answered, task waits) | correction | answer to the open question
otherwise          -> order or phone number: direct lookup
                   -> search by meaning (all-MiniLM-L6-v2, in memory) over pages, guides, live answers, tasks
                        guide/page  -> shown, the model words an answer from it
                        live answer -> read through existing services; figures never go to the model
                        task        -> conversation starts
                        nothing     -> the model talks freely, labelled "not from Ebee"
```

| Part | Where |
|---|---|
| HTTP, ADMIN only | `controller/AssistantController`, `AssistantActionController` |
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
- Only the admin who prepared an action can approve it, once, within 15 minutes, and only if it still comes
  to what was shown. A newer preview replaces the older one.
- The 0.6B model may suggest values from the opening message. A suggestion is kept only if the user typed it
  word for word. Questions and corrections are handled by code, so unusual phrasing may need rewording.
- To add a task: an entry in `actions.json` and a `ChatTask` component with the same id.

## Limits

The model is small. Free talk is often wrong and is labelled. It has no memory of earlier messages; only the
task in progress is remembered.

## Setup

1. Put `model.onnx` and `tokenizer.json` for all-MiniLM-L6-v2 in one folder. They come from the Spring AI
   repository, tag `v1.1.8`, folder `models/spring-ai-transformers/src/main/resources/onnx/all-MiniLM-L6-v2`.
   `model.onnx` SHA-256: `e3dde332c13808c718680e7bf74a574e7e5d06f55bd6e1527e51509dcb8206f3`.
2. In `.env`:

```
APP_ASSISTANT_ENABLED=true
ASSISTANT_EMBEDDING_DIR=/path/to/all-MiniLM-L6-v2
SPRING_AI_CHAT_MODEL=openai
MYLLM_BASE_URL=https://host/llm
MYLLM_API_KEY=
```

Never commit the key. MyLLM keys expire.

### Production is not ready yet

The `Dockerfile` runtime image is Alpine (musl). The embedding libraries need glibc, so search stays off
there. To enable it: move the runtime stage to a glibc image, add the two model files to the image or a
volume, and allow for the extra memory. Inside the server network use `http://myllm-api:8080`.

## Guidelines for AI behaviour

The model's own rules are in `prompts/guidelines.md`. Keep them short: the model has a 2048-token window.
Rules the **code** must enforce, because a small model cannot be relied on:

- Permissions and visibility are decided in Java before anything reaches the model.
- Only the retrieved guide and the user's question are sent. No business records or user details are added;
  whatever the user types, including a name or number, is part of the question.
- Questions are not logged.
- The model's text is plain text. It is never run, rendered as HTML, or used to choose a link or action.
- Answers with new numbers, links or mostly unsupported words are dropped. This check is rough: always
  show the written guide beside the answer.
- At most 8 model calls a minute (MyLLM allows 10 per key), no retries.
- Anything that changes data needs a separate design with a preview and an explicit approval. Never a tool
  the model can call by itself.

## Guidelines for writing knowledge

- A guide has `id`, `title`, `route`, `summary`, `keywords`, `about`, `related`, then numbered steps.
- Use the button names on screen, in `**bold**`. Change the guide in the same piece of work as the screen.
- `about` is how a person would describe the need, separated by `;`. It is searched, never shown.
- A new admin page gets an entry in `pages.json`.

## Checking retrieval

```
ASSISTANT_EMBEDDING_DIR=/path/to/all-MiniLM-L6-v2 ./mvnw test -Dtest=RetrievalQualityTest
```

CI skips it (no model files). Measured on 3 Dec 2026, before live answers were added:

| Questions | Right entry first | In the first three |
|---|---|---|
| `retrieval-questions.txt` (the content was tuned against these) | 25/25 | 25/25 |
| 14 questions written beforehand and not tuned against | 9/14 | 12/14 |

The second row is the realistic one.

After live answers were added, the answer actually shown was right for 38/38 questions in
`retrieval-questions.txt`, again tuned against, and all 4 unrelated questions were refused. The untuned set has
been looked at since, so write new questions before trusting a fresh figure.
