# Ebee Core — VPS Deployment Guide

## Overview

Ebee Core runs on a VPS at `129.121.117.178` using Docker Compose at `/opt/ebee-core/`.

## Architecture

```
nginx (443 → reverse proxy + static files)
  ├── ebee.lk          → public landing page (/usr/share/nginx/site)
  ├── admin.ebee.lk    → admin app (/usr/share/nginx/html)
  ├── buy.ebee.lk      → shop container (port 3000), /api → app
  ├── app (Spring Boot, port 8085) — /api, /ws on both hosts
  ├── db (PostgreSQL 16 + pgvector)
  ├── redis (7)
  ├── minio (S3-compatible object storage)
  └── myllm-api (external container) — /llm on ebee.lk
```

## Repositories

| Repo | URL | Purpose |
|------|-----|---------|
| Ebee_Core | https://github.com/tharshan2001/Ebee_Core | Backend (Spring Boot) + nginx config |
| bee-driver | https://github.com/tharshan2001/bee-driver | Driver mobile app (React Native/Expo) |
| Ebee_Admin | https://github.com/tharshan2001/Ebee_Admin | Admin web frontend |
| ebee-landing | https://github.com/tharshan2001/ebee-landing | Public landing page (Next.js static export) |
| bee-agent | https://github.com/tharshan2001/bee-agent | Shop for customers and agents (Next.js server, installable) |

## Environment Variables

See `.env.sample` in Ebee_Core. Required secrets:

- `DB_NAME` — PostgreSQL database name (`ebee_prod` or `ebee_test`)
- `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` — PostgreSQL
- `JWT_SECRET`, `JWT_RESET_SECRET` — JWT auth (>= 256 bits)
- `REDIS_HOST`, `REDIS_PORT` — Redis connection
- `MINIO_ACCESS_KEY`, `MINIO_SECRET_KEY`, `MINIO_BUCKET_NAME` — S3 storage
- `GMAIL_USERNAME`, `GMAIL_APP_PASSWORD` — Email notifications
- `APP_CORS_ALLOWED_ORIGINS` — Comma-separated CORS origins

## Database Management

Two separate PostgreSQL databases are used (both live on VPS):

| Database | Purpose | `DB_NAME` value | Status |
|----------|---------|-----------------|--------|
| `ebee_prod` | Production (live data) | `ebee_prod` | Standby |
| `ebee_test` | Testing (old `ebee_db` data) | `ebee_test` | **Active** |

The database name is driven by the `DB_NAME` env var in `.env`. Docker Compose uses it for `POSTGRES_DB`, the JDBC URL, and the healthcheck.

### ~~One-Time VPS Migration~~ (Completed — 2026-08-06)

> The migration below has already been run. `ebee_db` was renamed to `ebee_test` and a fresh `ebee_prod` was created. Flyway migrated `ebee_prod` automatically on startup.

<details>
<summary>Original migration steps (for reference)</summary>

```bash
ssh root@129.121.117.178
cd /opt/ebee-core

# Stop the app (keep db running)
docker compose stop app

# Rename current ebee_db → ebee_test
docker exec ebee-core-db-1 psql -U ebee -d postgres -c "ALTER DATABASE ebee_db RENAME TO ebee_test;"

# Create fresh production database
docker exec ebee-core-db-1 psql -U ebee -d postgres -c "CREATE DATABASE ebee_prod;"

# Update .env — set DB_NAME=ebee_prod and DB_URL to use it
sed -i 's/^DB_NAME=.*/DB_NAME=ebee_prod/' .env
sed -i 's|^DB_URL=.*|DB_URL=jdbc:postgresql://db:5432/${DB_NAME}|' .env

# Restart app (Flyway will run migrations on the empty ebee_prod)
docker compose up -d
```

</details>

### Switching Databases

Change `DB_NAME` and `DB_URL` in `/opt/ebee-core/.env`, then recreate the app. The deploy workflow uses the base
compose file, so the value in `.env` is what survives the next deploy.

```bash
cd /opt/ebee-core
sed -i 's/^DB_NAME=.*/DB_NAME=ebee_test/' .env
sed -i 's|^DB_URL=.*|DB_URL=jdbc:postgresql://db:5432/ebee_test|' .env
docker compose up -d --force-recreate --no-deps app
docker exec ebee-core-app-1 printenv DB_URL
```

For production, use `ebee_prod` in both lines. `docker-compose.test.yml` is only a one-off override and is not
persisted across deploys.

## Deployment

### 1. Backend (automated)

`.github/workflows/deploy.yml` runs after CI succeeds on `main`:

- pulls `ghcr.io/tharshan2001/ebee_core:latest`
- recreates the app with the base compose file, retries stale-name failures
- waits for Docker `healthy` and smoke-tests `https://ebee.lk/api/products?size=1`
- does **not** sync the VPS git checkout, `.env`, nginx config, compose files, or model files

When those server-side files change, update `/opt/ebee-core` manually and rebuild the affected container.

### 2. Admin frontend (automated)

`Ebee_Admin` CI builds `dist` with `VITE_API_URL=/api` and `VITE_WS_URL=/ws`, then uploads it to
`/opt/ebee-core/frontend/dist`. `frontend/dist` is bind-mounted into nginx, so no container restart is needed.
The admin app must be opened at `https://admin.ebee.lk`.

### 3. Landing page (automated)

`ebee-landing` CI builds the static `out/` directory and uploads it to `/opt/ebee-core/site/dist`. nginx serves
that folder at `https://ebee.lk`. No nginx restart is needed for a normal content deploy.

### 4. Shop (buy.ebee.lk)

`bee-agent` CI checks the app, publishes `ghcr.io/tharshan2001/bee-agent` and, when the repository variable
`DEPLOY_ENABLED` is `true`, copies `deploy/docker-compose.yml` to `/opt/ebee-shop` and starts the `shop` container.
The container joins the `ebee-core_default` network: nginx reaches it as `shop:3000`, and it reaches the API as
`app:8085`. nginx starts and the other sites stay up while it is not running.

One-time setup:

1. DNS: `buy.ebee.lk` points at `129.121.117.178` (done).
2. In `/opt/ebee-core/.env`, add `https://buy.ebee.lk` to `APP_CORS_ALLOWED_ORIGINS`, then recreate the app:

   ```bash
   cd /opt/ebee-core
   docker compose up -d --force-recreate --no-deps app
   ```

3. Issue the certificate:

   ```bash
   docker compose --profile tools run --rm certbot certonly --webroot -w /var/www/certbot -d buy.ebee.lk
   ```

4. In the `bee-agent` repository settings, under Actions, add the secrets `SSH_HOST`, `SSH_USER` and `SSH_KEY`,
   the variables `NEXT_PUBLIC_FIREBASE_*` (named in its `.env.example`) and `DEPLOY_ENABLED=true`.
5. Merge to `main` in `bee-agent` and wait for the deploy.
6. Bring in the nginx files and rebuild nginx:

   ```bash
   cd /opt/ebee-core
   git pull origin main
   docker compose up -d --build --force-recreate --no-deps nginx
   ```

7. Check `https://buy.ebee.lk`, sign in by SMS code, and open a product link.

Customer sign-in sends an SMS, so the server needs its `DIALOG_SMS_*` settings. Agent push needs
`NOTIFICATION_PUSH_ENABLED=true` and `FIREBASE_CONFIG_PATH` for the Firebase project the shop is built with.

Logs: `cd /opt/ebee-shop && docker compose logs -f shop`. To go back to an earlier version, set the image tag in
`/opt/ebee-shop/docker-compose.yml` to that commit's SHA and run `docker compose up -d` (the next deploy returns
to `latest`).

### 5. Driver App

```bash
# On local machine
cd sites/bee-driver
git fetch origin && git pull origin main
cd android && ./gradlew assembleDebug

# APK output: android/app/build/outputs/apk/debug/app-debug.apk
# Install on device: adb install android/app/build/outputs/apk/debug/app-debug.apk
```

### 6. Server-side full sync

```bash
# On VPS
cd /opt/ebee-core
git fetch origin && git pull origin main

# Only when nginx files or compose mounts changed — config is baked into the image
docker compose up -d --build --force-recreate --no-deps nginx

# Only when app-side server files changed
docker compose up -d --force-recreate --no-deps app
```

## Important Configuration

### Nginx — HTTP/2 and WebSocket

The `listen 443 ssl http2` directive **breaks WebSocket** on this nginx version. Use `listen 443 ssl` instead.

```nginx
# CORRECT (in nginx/nginx.https.conf)
listen 443 ssl;

# WRONG — breaks WebSocket
listen 443 ssl http2;
```

The nginx config is copied into the image by `nginx/Dockerfile`. After changing a config file, rebuild the
container; `nginx -s reload` alone keeps the old config:
```bash
cd /opt/ebee-core
docker compose up -d --build --force-recreate --no-deps nginx
```

### Nginx — WebSocket Proxy

WebSocket endpoint at `/ws` must be proxied to the backend:

```nginx
location /ws {
    proxy_pass http://app:8085;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_set_header Host $host;
}
```

### CORS

The backend WebSocket endpoint uses `setAllowedOriginPatterns` from `APP_CORS_ALLOWED_ORIGINS`. Ensure the env var includes all frontend origins:

```
APP_CORS_ALLOWED_ORIGINS=https://ebee.lk,https://www.ebee.lk,https://admin.ebee.lk,https://buy.ebee.lk
```

## STOMP/WebSocket Endpoints

| Endpoint | Type | Auth | Purpose |
|----------|------|------|---------|
| `/ws` | SockJS | JWT Bearer | Admin web STOMP connection |
| `/ws/websocket` | Raw WS | JWT Bearer | Driver app STOMP connection |
| `/app/driver-locations/update` | SEND | DRIVER | Driver sends location |
| `/app/driver-locations/snapshot` | SEND | ADMIN | Admin requests all driver locations |
| `/topic/driver-locations` | SUBSCRIBE | ADMIN/SUPER_ADMIN | Live location broadcast |
| `/user/queue/driver-locations-snapshot` | SUBSCRIBE | ADMIN/SUPER_ADMIN | Snapshot response |

## Driver Location Flow

1. Driver app connects via SockJS → `/ws/websocket` with JWT Bearer token
2. `WebSocketAuthInterceptor.preSend()` authenticates the STOMP CONNECT frame
3. Driver sends location to `/app/driver-locations/update` (throttled 5s via Redis SETNX)
4. `DriverLocationService.updateLocation()` stores in Redis (`driver:location:{id}`, 5min TTL) and broadcasts to `/topic/driver-locations`
5. Admin receives live update via `/topic/driver-locations` subscription

## Redis Keys

| Key Pattern | TTL | Purpose |
|-------------|-----|---------|
| `driver:location:{id}` | 5 min | Latest driver location |
| `driver:ratelimit:{id}` | 5 sec | Location update rate limiter |

## Common Issues

### Driver STOMP not connecting
- Use **SockJS** (`https://ebee.lk/ws`) not raw WebSocket
- Driver app: `@stomp/stompjs` v7 with `new SockJS(url)` factory
- Admin app: same SockJS approach

### Admin tracking page shows no drivers
- Check admin STOMP connection indicator (top bar — green = connected)
- Refresh the page if STOMP disconnected
- Check backend logs: `docker logs ebee-core-app-1 | grep Snapshot`
- Check Redis: `docker exec ebee-core-redis-1 redis-cli KEYS "driver:location:*"`

### Location stops after one update
- Driver app uses `getCurrentPositionAsync` polling (3s interval) instead of `watchPositionAsync`
- `watchPositionAsync` silently stops on some Android devices

### WebSocket 101 but no STOMP frames in backend
- Check nginx is not using `http2` on port 443 (breaks WebSocket upgrade)
- Check `proxy_http_version 1.1`, `Upgrade`, and `Connection` headers are set

## Useful Commands

```bash
# Check which database is active
docker exec ebee-core-app-1 printenv DB_URL

# Backend logs
docker logs -f ebee-core-app-1 | grep -E "Broadcast|Snapshot|ERROR"

# List databases
docker exec ebee-core-db-1 psql -U ebee -d postgres -c "\l" | grep ebee

# Redis driver locations
docker exec ebee-core-redis-1 redis-cli KEYS "driver:location:*"
docker exec ebee-core-redis-1 redis-cli GET "driver:location:<id>"

# Nginx logs
docker logs ebee-core-nginx-1 --tail 50

# Restart specific service
docker compose restart app
docker compose restart nginx

# Full redeploy
docker compose down && docker compose up -d
```

## Public site on ebee.lk, admin on admin.ebee.lk

| Address | Serves | Folder on the server |
|---------|--------|----------------------|
| ebee.lk | Public site ([ebee-landing](https://github.com/tharshan2001/ebee-landing)) | `/opt/ebee-core/site/dist` |
| admin.ebee.lk | Admin app | `/opt/ebee-core/frontend/dist` |
| buy.ebee.lk | Shop ([bee-agent](https://github.com/tharshan2001/bee-agent)) | `shop` container |

`/api` and `/ws` work on both addresses, so the phone apps keep using `ebee.lk`. `/llm` is also exposed on
`ebee.lk` through the nginx → `myllm-api` proxy.

### Cutover status

DNS for `admin.ebee.lk` points at `129.121.117.178`. The one-time cutover requires:

1. Issue the `admin.ebee.lk` certificate (nginx must already be able to answer the webroot check):

   ```bash
   cd /opt/ebee-core
   docker compose --profile tools run --rm certbot certonly --webroot -w /var/www/certbot -d admin.ebee.lk
   ```

2. In `/opt/ebee-core/.env`, include `https://admin.ebee.lk` in `APP_CORS_ALLOWED_ORIGINS`, then recreate the app:

   ```bash
   docker compose up -d --force-recreate --no-deps app
   ```

3. Build and upload the landing page (or let `ebee-landing` CI do it):

   ```bash
   cd ebee-site
   npm ci && npm run build
   ssh root@129.121.117.178 mkdir -p /opt/ebee-core/site/dist
   scp -r out/. root@129.121.117.178:/opt/ebee-core/site/dist/
   ```

4. On the server, update the checkout and rebuild nginx. `nginx -s reload` is not enough because the config is
   baked into the image:

   ```bash
   cd /opt/ebee-core
   git pull origin main
   docker compose up -d --build --force-recreate --no-deps nginx
   ```

5. Verify `https://ebee.lk` (landing page), `https://admin.ebee.lk` (sign in), both `/api/products?size=1`
   endpoints, and `https://ebee.lk/llm/health`.

Staff must open `admin.ebee.lk`, sign in again, and reinstall the app if they had installed it. The public site's
`sw.js` removes the old admin offline cache from browsers that used `ebee.lk` before.

To roll back nginx, check out the previous backend commit and repeat the nginx rebuild command.

## Changing files on the server

The server's checkout follows `main`, nginx files included. The same nginx also serves rajananthlaw.com, a separate
site, so be careful with it:

- Change files here first, merge, then on the server run `git status` (it must show no changed files) and
  `git pull --ff-only`. Pulling only changes files; nothing restarts.
- For an nginx change, copy the file into the running container, check it and reload:
  `docker cp`, `docker exec ebee-core-nginx-1 nginx -t`, `docker exec ebee-core-nginx-1 nginx -s reload`.
  Do not recreate the nginx container without checking afterwards that rajananthlaw.com still opens.

## Backups

- **On the server (running since 27 December 2026):** the systemd timer `ebee-backup.timer` runs
  `/usr/local/sbin/ebee-backup` at 01:30 Sri Lanka time. It dumps every Ebee database into `/opt/backups/ebee`,
  checks each dump and keeps 14 days. It restarts nothing. See the last run with `journalctl -u ebee-backup -n 20`.
- **From the admin:** kept in `/app/backups` inside the app container. Until the server's `docker-compose.yml` has the
  `backup_data` volume from this repository, every deploy deletes them. The app's own nightly dump (`BACKUP_NIGHTLY`)
  is not needed while the timer above runs.
- **Still to do:** a copy off the server. Until then, losing the server loses the backups too. Uploaded files (MinIO)
  are not backed up yet.

To check a dump, restore it into a throwaway container, never into the live database.

## Storage console

The MinIO console is not served at `storage.ebee.lk` (closed on the server on 27 December 2026). Use
`ssh -L 9001:127.0.0.1:9001 <server>` and open `http://localhost:9001`.
