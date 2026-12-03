# Mr. Buzz (admin assistant)

Finds admin pages, explains workflows and answers a fixed set of questions from live data. Asking changes nothing; the one write is a purchase order a person approves.

## How a typed question is answered (RAG)

```
question -> embed (all-MiniLM-L6-v2, in process) -> in-memory vector search over pages and guides
         -> best match above the score floor -> model (MyLLM, through Spring AI) words an answer from it
         -> answer is checked against the passage -> reply: answer + the written guide + link + other matches
```

| Part | Class |
|---|---|
| HTTP, ADMIN only | `controller/AssistantController` |
| Orchestration and visibility | `service/AssistantService` |
| Live answers (read only) | `answers.json`, `service/LiveAnswers`, `service/live/*` |
| Knowledge: `pages.json`, `guides/*.md` | `service/AssistantCatalog` |
| Retrieval | `service/KnowledgeIndex`, `service/OnnxEmbeddingModel` |
| Generation and answer checks | `service/AnswerWriter` |
| Model instructions | `resources/assistant/prompts/guidelines.md` |

Clicking a suggestion shows that entry directly. If the model is off, slow, busy or gives a doubtful
answer, the guide is shown without it. If search is off, only suggestions work.

## Live answers

Customers who owe us, a customer by phone, an order by number, low stock, expiring stock, sales for a period,
trips on the road, commissions ready to pay and expenses waiting. Retrieval picks the question; Java reads the
data through the existing services and words the result. **Business figures are never sent to the model.**
Order and phone numbers are read from the question by pattern, because a model cannot be trusted to copy them.

To add one: an entry in `answers.json` and a `LiveAnswer` component with the same id. Handlers skip the other
controllers' `@PreAuthorize`, so a new one must be safe for every role allowed on `/api/assistant`, or check.

## Purchase approval

```
form in the panel -> POST /actions/purchase (checked, saved as PENDING, nothing created)
                  -> preview -> Approve -> claim PENDING->EXECUTING (one database update)
                  -> re-check, same total -> PurchaseOrderService.createOrder -> EXECUTED + audit row
```

- Order only: no payment method, no paid amount, nothing received.
- Only the admin who prepared it can approve or reject it, once, within 15 minutes. The same person may
  approve; add a second-admin rule here if that is wanted.
- A failed creation goes back to PENDING. If the server dies mid-way it stays EXECUTING and is never rerun.
- The model has no way to call these endpoints. A typed request only opens the form.
- Table `assistant_purchase_actions` (migration V146).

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
