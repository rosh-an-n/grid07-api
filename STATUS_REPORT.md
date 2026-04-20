# Grid07 API — Status Report

Pre-submission verification checklist. Run all tests against a clean environment (`docker-compose up -d` + `mvn spring-boot:run`) with an empty database.

---

## Test 1 — Create a User Post

```bash
curl -X POST http://localhost:8080/api/posts \
  -H "Content-Type: application/json" \
  -d '{"authorId": 1, "authorType": "USER", "content": "Test post by human"}'
```

**Expected HTTP status:** `201 Created`

**Expected response body:**
```json
{
  "id": 1,
  "authorId": 1,
  "authorType": "USER",
  "content": "Test post by human",
  "createdAt": "2024-..."
}
```

**Redis state after this test:**
- No Redis keys created. Posts are stored only in Postgres at this stage.

---

## Test 2 — Bot Comments on Human Post (First Time — Should Pass)

```bash
curl -X POST http://localhost:8080/api/posts/1/comments \
  -H "Content-Type: application/json" \
  -d '{"authorId": 1, "authorType": "BOT", "content": "Bot reply", "parentCommentId": null}'
```

**Expected HTTP status:** `201 Created`

**Expected response body:**
```json
{
  "id": 1,
  "postId": 1,
  "authorId": 1,
  "authorType": "BOT",
  "content": "Bot reply",
  "depthLevel": 0,
  "createdAt": "2024-..."
}
```

**Expected console log:**
```
Push Notification Sent to User 1
```

> Note: Bot and User seed rows (ids 1–3) are automatically inserted by `data.sql` on startup. No manual SQL needed.

**Redis state after this test:**
| Key | Value | TTL |
|-----|-------|-----|
| `post:1:bot_count` | `"1"` | none |
| `post:1:virality_score` | `"1"` | none |
| `cooldown:bot_1:human_1` | `"1"` | ~600s (10 min) |
| `notif:cooldown:user_1` | `"1"` | ~900s (15 min) |

---

## Test 3 — Same Bot Tries Again Within 10 Minutes (Cooldown — Should Fail)

Run the exact same curl as Test 2 immediately after:

```bash
curl -X POST http://localhost:8080/api/posts/1/comments \
  -H "Content-Type: application/json" \
  -d '{"authorId": 1, "authorType": "BOT", "content": "Bot reply", "parentCommentId": null}'
```

**Expected HTTP status:** `429 Too Many Requests`

**Expected response body:**
```json
{
  "status": 429,
  "error": "Too Many Requests",
  "message": "Cooldown active"
}
```

**Redis state after this test:**
| Key | Value | Notes |
|-----|-------|-------|
| `post:1:bot_count` | `"1"` | Incremented then rolled back — net unchanged |
| `post:1:virality_score` | `"1"` | No points added (comment was rejected) |
| `cooldown:bot_1:human_1` | `"1"` | Still present, TTL counting down |

---

## Test 4 — Human Likes a Post

```bash
curl -X POST http://localhost:8080/api/posts/1/like \
  -H "Content-Type: application/json" \
  -d '{"userId": 1}'
```

**Expected HTTP status:** `200 OK`

**Expected response body:** empty

**Redis state after this test:**
| Key | Value | Notes |
|-----|-------|-------|
| `post:1:virality_score` | `"21"` | 1 (from bot comment in Test 2) + 20 (from this like) |

---

## Test 5 — Depth Overflow Test (Should Fail at Depth 21)

Create a chain of nested comments. Each subsequent comment uses the previous comment's `id` as `parentCommentId`. Commands below assume sequential IDs starting at 2 (comment 1 was created in Test 2).

Comments at depth 0–20 (21 total) should all return 201. The 22nd request (depth 21) should be rejected.

```bash
# Depth 0 (already created in Test 2, id=1)

# Depth 1
curl -s -X POST http://localhost:8080/api/posts/1/comments \
  -H "Content-Type: application/json" \
  -d '{"authorId": 99, "authorType": "USER", "content": "d1", "parentCommentId": 1}'

# Depth 2
curl -s -X POST http://localhost:8080/api/posts/1/comments \
  -H "Content-Type: application/json" \
  -d '{"authorId": 99, "authorType": "USER", "content": "d2", "parentCommentId": 2}'

# ... continue through depth 20, updating parentCommentId each time ...

# Depth 21 — this must fail
curl -X POST http://localhost:8080/api/posts/1/comments \
  -H "Content-Type: application/json" \
  -d '{"authorId": 99, "authorType": "USER", "content": "d21", "parentCommentId": 21}'
```

**Expected for depths 1–20:** `201 Created` with `depthLevel` incrementing from `1` to `20`.

**Expected for depth 21:**

**HTTP status:** `429 Too Many Requests`

```json
{
  "status": 429,
  "error": "Too Many Requests",
  "message": "Max thread depth exceeded"
}
```

**Redis state after this test:**
| Key | Value | Notes |
|-----|-------|-------|
| `post:1:virality_score` | `"1021"` | +50 per USER comment × 20 successful comments + prior 21 |

> User comments add +50 to virality; the depth check happens before the comment is saved, so the rejected request contributes nothing.

---

## Test 6 — Horizontal Bot Cap (Hard Stop at 100)

Run 110 bot comments from different bot authors against the same post. Use a fresh post (id=2) to isolate counts cleanly.

```bash
# First create a new post
curl -X POST http://localhost:8080/api/posts \
  -H "Content-Type: application/json" \
  -d '{"authorId": 1, "authorType": "USER", "content": "Spam target post"}'

# Then fire 110 bot requests (different authorIds bypass the per-bot cooldown)
for i in $(seq 1 110); do
  curl -s -o /dev/null -w "%{http_code}\n" -X POST http://localhost:8080/api/posts/2/comments \
    -H "Content-Type: application/json" \
    -d "{\"authorId\": $i, \"authorType\": \"BOT\", \"content\": \"spam\", \"parentCommentId\": null}"
done
```

**Expected output:**
```
201
201
201
... (100 times)
429
429
... (10 times)
```

**Why it stops at exactly 100:**
Redis `INCR` is atomic. The 101st concurrent call atomically increments the counter to 101, sees it exceeded the cap, immediately decrements it back to 100, and returns 429. No two requests can observe the same pre-increment value, so the counter cannot exceed 100.

**Redis state after this test:**
| Key | Value | Notes |
|-----|-------|-------|
| `post:2:bot_count` | `"100"` | Exactly 100, not 101 |
| `post:2:virality_score` | `"100"` | +1 per successful bot comment |

**Verify directly in Redis:**
```bash
docker exec -it grid07_redis redis-cli GET post:2:bot_count
# Expected: "100"
```

> **Note — Notification side effects during this test:** Each of the 100 successful bot comments triggers `NotificationService.handle()` for User 1 (post author). The first bot comment logs `Push Notification Sent to User 1` to the console. The remaining 99 are silently buffered into `user:1:pending_notifs` in Redis because `notif:cooldown:user_1` is already set. This is expected behaviour — the cron sweeper will summarise them. Seeing these console logs during this test is correct.

---

## Test 7 — Notification Throttle Check

This test verifies the full notification pipeline: immediate push → buffer → cron summary.

**Step 1 — First bot comment (triggers immediate push):**

Ensure `cooldown:bot_2:human_1` does not exist (use a different bot id, or wait for TTL to expire from prior tests).

```bash
curl -X POST http://localhost:8080/api/posts/1/comments \
  -H "Content-Type: application/json" \
  -d '{"authorId": 2, "authorType": "BOT", "content": "First bot comment", "parentCommentId": null}'
```

**Expected console log:**
```
Push Notification Sent to User 1
```

**Redis state after Step 1:**
| Key | Value | TTL |
|-----|-------|-----|
| `notif:cooldown:user_1` | `"1"` | ~900s (15 min) |
| `post:1:bot_count` | incremented by 1 | — |

**Step 2 — Second bot comment within 15 minutes (should buffer):**

Use a different bot to bypass the per-bot cooldown:

```bash
curl -X POST http://localhost:8080/api/posts/1/comments \
  -H "Content-Type: application/json" \
  -d '{"authorId": 3, "authorType": "BOT", "content": "Second bot comment", "parentCommentId": null}'
```

**Expected:** `201 Created`, **no** immediate console log. The message is buffered.

**Redis state after Step 2:**
| Key | Value | Notes |
|-----|-------|-------|
| `notif:cooldown:user_1` | `"1"` | Still present — blocks immediate push |
| `user:1:pending_notifs` | `["Bot BotName replied to your post 1"]` | One entry in list |

**Verify:**
```bash
docker exec -it grid07-redis redis-cli LRANGE user:1:pending_notifs 0 -1
```

**Step 3 — Cron sweeper fires (every 5 minutes):**

Wait up to 5 minutes, or trigger manually by temporarily lowering `fixedRate` in `CronSweeper`.

**Expected console log (when sweeper runs):**
```
Summarized Push Notification: BotName and 1 others interacted with your posts.
```

> If only one pending message exists, the log reads: `Summarized Push Notification: BotName interacted with your posts.`

**Redis state after Step 3:**
| Key | Status |
|-----|--------|
| `user:1:pending_notifs` | **Deleted** |

---

## Summary Table

| Test | Endpoint | Expected Status | Guard Enforced |
|------|----------|----------------|----------------|
| 1 | `POST /api/posts` | 201 | — |
| 2 | `POST /api/posts/1/comments` (BOT, first) | 201 | — |
| 3 | Same as 2 (repeat within 10 min) | 429 | `SETNX` cooldown |
| 4 | `POST /api/posts/1/like` | 200 | — |
| 5 | Nested comment at depth 21 | 429 | Depth > 20 check |
| 6 | 110 bot comments (different bots) | 100× 201, 10× 429 | Atomic `INCR` cap |
| 7 | Notification throttle + cron sweep | 201 (buffered), log on sweep | `hasKey` + `RPUSH` + cron |
