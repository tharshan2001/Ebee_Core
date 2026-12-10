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
                   -> search by meaning (all-MiniLM-L6-v2, in memory) over pages, guides, live answers, tasks;
                      the kind of question counts too ("how" suits a guide, "how much" or "which" figures,
                      "add / register / record" a task)
                        clear match:
                          guide/page  -> shown as written (the model never rewords it)
                          live answer -> read through existing services; figures never go to the model
                          task        -> conversation starts, only if doing something was asked for
                        unsure        -> up to three choices, plus "just chat"; the pick is sent back as `choice`
                        nothing near:
                          "and ...", "what about ..." after a question about figures -> those figures again
                          anything else -> the model talks freely, labelled "not from Ebee"
```

| Part | Where |
|---|---|
| HTTP, ADMIN only | `controller/AssistantController`, `AssistantActionController` |
| Streaming | `POST /api/assistant/chat/stream`: one JSON object a line, `{"text": ...}` (the reply so far) then `{"reply": ...}` |
| Routing a message | `service/AssistantService`, `service/Ranking` (show, ask or talk; thresholds) |
| Collecting values and corrections | `service/TaskConversation`, `service/ValueExtractor` |
| Tasks | `actions.json`, `service/task/*` |
| Preview, approve, reject | `service/ActionService`, table `assistant_actions` |
| Live answers | `answers.json`, `service/LiveAnswers`, `service/live/*` |
| Search and model | `service/KnowledgeIndex`, `OnnxEmbeddingModel`, `AnswerWriter` |
| Model instructions | `prompts/chat.md` (free talk) |

## Forms

For product, supplier, customer, expense, category, unit and location, an app that sends `forms: true` gets a
`FORM` reply naming the form. The admin fills it in, sees a summary, and the browser saves it through the page's
own endpoint with the admin's sign-in. The assistant writes nothing, so that endpoint's `@PreAuthorize` and
validation are what apply. Older apps keep the conversation below. To add a form: its key in `service/Forms`, an
entry in `forms.json` (unless a task already exists), and a definition in the admin's `components/assistant/forms`.


Changing what exists is also by form: `service/Changes` reads "edit / delete / deactivate / activate <record>"
from the words (search by meaning confuses adding with deleting) and names a form such as `supplier-edit`. The app
then has the admin pick the record, change or confirm it, and check a summary. Products, suppliers, customers,
categories, units and locations are covered, as far as each has an endpoint; expenses stay on their page.

`service/NewRecords` reads "add / create / place ..." the same way for agents, drivers, price groups, VAT rates,
bank accounts, reminders, variation templates, stock transfers and adjustments, recipes, production runs, combos,
trips, orders and purchase orders. Apps without forms are unaffected. "Assign orders to a trip"
(also "add order to it") gets its own form, offering the trip just created in the chat.

`service/Lookups` reads "get Nimal's complete details" or "I want a customer's details" and names a view with what
to search for (`query`). The app searches customers, suppliers, agents and drivers (and products when named) and
shows the record. Nothing about it is sent back to the assistant or the model.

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

The model's rules are in `prompts/chat.md`. Keep them short: the model has a 2048-token window.
Rules the **code** must enforce, because a small model cannot be relied on:

- Permissions and visibility are decided in Java before anything reaches the model.
- Written guides are shown as written. The model does not reword them: tested on 3 Dec 2026, it told an admin to
  add unknown addresses to the IP whitelist, and passed the checks of the time.
- Free talk sends the question and the earlier lines above. No business records or user details are added;
  whatever the user types, including a name or number, is part of what is sent. So is the opening message of a
  task, to pick values out of it.
- Questions are not logged.
- The model's text is plain text. It is never run, rendered as HTML, or used to choose a link or action. Free
  talk cannot be checked; only links are refused.
- At most 8 model calls a minute (MyLLM allows 10 per key), no retries.
- Anything that changes data needs a separate design with a preview and an explicit approval. Never a tool
  the model can call by itself.

## Guidelines for writing knowledge

- A guide has `id`, `title`, `route`, `summary`, `keywords`, `about`, `related`, then numbered steps.
- Use the button names on screen, in `**bold**`. Change the guide in the same piece of work as the screen.
- `about` is how a person would describe the need, separated by `;`. It is searched, never shown.
- A new admin page gets an entry in `pages.json` and at least one guide in its `related` list, so every screen
  can answer "how do I…" without falling back to free chat.

## Missed questions

**Not what I meant** under an answer saves the question and what was shown (no user) to
`assistant_missed_questions`, through `POST /api/assistant/misses`. Read them with:

```sql
SELECT created_at, question, shown_kind, shown_title FROM assistant_missed_questions ORDER BY created_at DESC;
```

Add the wording people used to the right entry's `about` or `keywords`.

## Checking retrieval and routing

```
ASSISTANT_EMBEDDING_DIR=/path/to/all-MiniLM-L6-v2 ./mvnw test -Dtest='*QualityTest'
```

CI downloads the model files and runs both. `RoutingQualityTest` is the one to read: it sends English questions
through the real routing. Measured on 3 Dec 2026:

| Questions | Right | Offered as a choice | Wrong or missed | Chat opened something |
|---|---|---|---|---|
| `routing-questions.txt` (39 admin, 16 chat; tuned on) | 29 (was 20) | 7 | 3 | 2 (was 5) |
| `routing-holdout.txt` (28 admin, 10 chat; never tuned on) | 24 (was 25) | 1 | 3 | 0 (was 0) |

The held-out questions were worded closer to the guides and already scored well, so they show no gain, only that
little was lost. Do not tune on them. `RetrievalQualityTest` (`retrieval-questions.txt`) scores search alone, on
questions the content was written against, and flatters it.
