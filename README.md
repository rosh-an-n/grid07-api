# Grid07 API

## Run

```bash
docker-compose up -d
mvn spring-boot:run
```

## Thread Safety

Bot reply limits are enforced using Redis atomic INCR. When a bot tries to comment, the `bot_count` key is incremented atomically. If the returned value exceeds 100, it is immediately decremented and a 429 is returned. Since Redis processes INCR as a single atomic operation, no two concurrent requests can read the same pre-increment value — making it impossible for the count to exceed 100 even under 200 simultaneous requests.

Cooldowns use Redis SETNX (`setIfAbsent`) with a TTL, which is also atomic — only one request can set the key, all others see it already exists and are blocked.
