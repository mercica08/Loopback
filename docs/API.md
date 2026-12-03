# LoopBack API (Phase 3B)

All paths start with `/api`. Everything except the "public" rows needs the header `Authorization: Bearer <token>`
(the token comes from `POST /api/auth/login`). Errors always look like
`{"status":409,"code":"OVER_ALLOCATION","message":"...","fieldErrors":[]}`.
Dates are ISO text in Chennai time, e.g. `2026-11-10T10:00:00`.

| Method and path | Who | Body / notes |
|---|---|---|
| POST `/auth/register` | public | role DONOR, NGO or VOLUNTEER plus profile fields |
| POST `/auth/login` | public | `{email, password}` |
| GET `/me` | any | your profile and dashboard actions |
| GET `/reference/areas`, `/reference/categories` | public | lists for forms |
| GET `/health` | public | database check |
| GET `/notifications`, POST `/notifications/{id}/read`, POST `/notifications/read-all` | any | your inbox |
| POST `/donations` | donor | `{categoryId,itemName,description,condition,totalQuantity,allowSplit,areaId,pickupAddress,handlingInstructions,slots:[{start,end}]}` |
| GET `/donations/mine` | donor | your donations with quantities |
| GET `/donations/browse?categoryId=&areaId=` | NGO | open donations, address hidden |
| GET `/donations?status=` | admin | every donation |
| GET `/donations/{id}` | any | what you see depends on your role |
| PUT `/donations/{id}` | donor | `{description,handlingInstructions,pickupAddress,totalQuantity}` (before acceptance) |
| POST `/donations/{id}/withdraw` | donor | only with no active requests |
| GET `/donations/{id}/timeline` | donor, admin | audit history |
| GET `/donations/{id}/requests` | donor, admin | requests for the donation |
| POST `/donations/{id}/requests` | NGO | `{quantity, needId?}` |
| POST `/donations/{id}/accept` | donor | `{requestIds:[..], slotId, consolidate}`; consolidate=true makes one volunteer plan |
| GET `/requests/mine` | NGO | your requests |
| POST `/requests/{id}/cancel` | NGO | pending only |
| POST `/requests/{id}/reject` | donor | `{reason?}` |
| POST `/requests/{id}/handover` | volunteer | `{quantity}` items handed to that NGO |
| GET/POST `/ngo/needs`, POST `/ngo/needs/{id}/close` | NGO | `{categoryId,description,quantityNeeded,urgency,neededBy}` |
| GET `/plans/open`, GET `/plans/mine` | volunteer (open also admin) | unclaimed / your tasks |
| GET `/plans/{id}` | involved users | plan details |
| POST `/plans/{id}/claim`, `/release` | volunteer | take or give back a pickup |
| POST `/plans/{id}/pickup` | volunteer | `{quantity}` collected |
| POST `/plans/{id}/donor-confirm` | donor | confirm the volunteer's pickup |
| POST `/plans/{id}/handover` | donor | `{quantity}` handed to the NGO (direct plans) |
| POST `/plans/{id}/assign` | admin | `{volunteerId}` |
| GET `/deliveries/mine` | NGO | handovers waiting for you |
| POST `/deliveries/{recordId}/confirm` | NGO | `{quantity}` you really received |
| GET `/admin/accounts?status=PENDING` | admin | registrations |
| POST `/admin/accounts/{userId}/{approve|reject|suspend|reactivate}` | admin | |
| GET `/admin/disputes?openOnly=true` | admin | quantity disputes |
| POST `/admin/disputes/{recordId}/resolve` | admin | `{finalQuantity, note}` |

## Phase 3C: recovery endpoints
| Method and path | Who | Body / notes |
|---|---|---|
| POST `/requests/{id}/collection-failed` | donor of it, the organisation, the assigned volunteer, admin | `{reason?}`; opens a recovery case. Repeating it changes nothing |
| GET `/donations/{id}/recovery` | donor, admin | cases with every matching attempt and its ranking |
| GET `/recovery/offers` | NGO | offers waiting for your answer |
| POST `/recovery/offers/{requestId}/agree`, `/decline` | NGO | decline cancels the whole proposal and re-matches |
| POST `/recovery/plans/{planId}/approve`, `/decline` | donor | approve needs every organisation to have agreed |
| GET `/admin/recovery`, POST `/admin/recovery/run`, POST `/admin/recovery/cases/{id}/attempt` | admin | unfinished cases / run the sweep now / re-match one case |
| POST `/donations/{id}/slots` | donor | `{start,end}` add a pickup time |
| GET `/plans/{id}/requests` | people in the plan | organisations and quantities inside a plan |
