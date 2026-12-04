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

Product images and an expense receipt were saved through the forms on 4 December 2026, against a stand-in S3 server.

## Built: change an existing record (pick, change or confirm, summary)
| Record | Edit | Delete | Deactivate | Activate |
|---|---|---|---|---|
| Product | yes | yes (switches off) | yes | yes |
| Supplier | yes | | yes | no endpoint |
| Customer | yes | no endpoint | no endpoint | no endpoint |
| Category | yes | yes (switches off) | | |
| Unit | yes | yes (erases) | | |
| Location | yes (Active tick) | no endpoint | | |

Left on the page: product image removal and stock unit, customer credit limit and price group, expense approval.

## Built later: more create forms (all ADMIN endpoints; order also allows AGENT)
Agent, driver, price group, VAT rate, bank or cash account, reminder, variation template, stock transfer (draft),
stock adjustment, recipe, production run, combo, trip, order, purchase order.

Left on the pages: order discounts, packs and combos; combo offers; receiving or paying a purchase order.

## Not built
- Create: messages (sends SMS or email to many people), commission settings (one default rate, edited on its page).
- Update, delete, activate and deactivate beyond the records above.
- Admin accounts and IP whitelist (SUPER_ADMIN matters).
- Money movements (payments, refunds, payouts, period close, database restore): recommended to stay on their pages.

## Security findings from this review
1. An ADMIN could change a SUPER_ADMIN account, including its password (`PATCH /api/users/{id}`), and deactivate
   it. Fixed in https://github.com/tharshan2001/Ebee_Core/pull/88 (merged 4 December 2026).
2. `LeadController` has no `@PreAuthorize`: from the code, any signed-in user can list, create and convert leads.
3. `POST /api/expenses` with an empty multipart body answers 500 rather than 400.
