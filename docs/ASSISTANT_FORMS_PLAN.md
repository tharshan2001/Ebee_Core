# Mr. Buzz forms: where it stands (3 December 2026)

## Built: create, by form, with a summary before saving
| Form | Saved through | Endpoint allows | File upload |
|---|---|---|---|
| Product | POST /api/products | ADMIN | images |
| Supplier | POST /api/suppliers | ADMIN | |
| Customer | POST /api/customers | ADMIN, AGENT | |
| Expense | POST /api/expenses | ADMIN, AGENT, DRIVER | receipt |
| Category | POST /api/categories | ADMIN | |
| Unit | POST /api/pricing/units | ADMIN | |
| Location | POST /api/locations | ADMIN | |

The chat itself is ADMIN and SUPER_ADMIN only. Checked on a scratch backend: anonymous requests got 401; AGENT and
DRIVER got 403 from the chat and from every endpoint above that does not list them (expense roles read from code).

Not checked: a product image or expense receipt saved to storage (none ran in the scratch setup).

## Not built yet
- Create: agent (photo), driver, combo, variation template, recipe, production run, price group, tax rate, bank
  account, reminder, order, trip, purchase order (form), stock adjustment, stock transfer, commission rate, message.
- Update, delete, activate and deactivate for every feature. These need a record picker first.
- Admin accounts and IP whitelist (SUPER_ADMIN matters): only after the fix below.
- Money movements (payments, refunds, payouts, period close, database restore): recommended to stay on their pages.

## Security findings from this review
1. An ADMIN could change a SUPER_ADMIN account, including its password (`PATCH /api/users/{id}`), and deactivate
   it. Fix in https://github.com/tharshan2001/Ebee_Core/pull/88 (open on 3 December 2026).
2. `LeadController` has no `@PreAuthorize`: from the code, any signed-in user can list, create and convert leads.
3. `POST /api/expenses` with an empty multipart body answers 500 rather than 400.
