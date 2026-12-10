# Deployment Guide

## VPS Information
- **IP**: `129.121.117.178`
- **SSH**: `ssh root@129.121.117.178`
- **Location**: `/opt/ebee-core` (backend + nginx), `/opt/ebee-core/frontend/dist` (admin), `/opt/ebee-core/site/dist` (landing)

## Services
| Service | Container | Port |
|---------|-----------|------|
| app | ebee-core-app | 8085 |
| nginx | ebee-core-nginx | 80, 443 |
| db | ebee-core-db | 5432 |
| redis | ebee-core-redis | 6379 |
| minio | ebee-core-minio | 9000, 9001 |
| myllm-api | external container | 8080 (via `/llm`) |

`ebee.lk` serves the landing page, `admin.ebee.lk` serves the admin app, and `/api` + `/ws` work on both.

## Database

Current target: **`ebee_test`** (testing database). `ebee_prod` also exists in the same `db` container.

Set the target in `/opt/ebee-core/.env`:

```bash
DB_NAME=ebee_test
DB_URL=jdbc:postgresql://db:5432/ebee_test
```

Keep this in `.env` (not only a one-off Compose override): the deploy workflow recreates the app with the
base `docker-compose.yml`, so the next deploy will otherwise switch back to whatever `DB_NAME` says.

Check the live target:

```bash
docker exec ebee-core-app-1 printenv DB_URL
docker exec ebee-core-db-1 psql -U ebee -d postgres -tAc \
  "SELECT datname, count(*) FROM pg_stat_activity WHERE datname LIKE 'ebee%' GROUP BY datname ORDER BY 1;"
```

Switch to production (reverse the values for test):

```bash
cd /opt/ebee-core
sed -i 's/^DB_NAME=.*/DB_NAME=ebee_prod/' .env
sed -i 's|^DB_URL=.*|DB_URL=jdbc:postgresql://db:5432/ebee_prod|' .env
docker compose up -d --force-recreate --no-deps app
```

`docker-compose.test.yml` is useful for a one-off test run, but it is not persisted across deploys.

## Deployment Workflow

GitHub Actions deploy (`.github/workflows/deploy.yml`) runs after CI succeeds on `main`:

- uses `concurrency: deploy-production` so only one production deploy runs at a time
- pulls `ghcr.io/tharshan2001/ebee_core:latest`
- recreates the app with base compose (`--no-deps app`) and retries on Docker name-race failures
- waits for Docker health and smoke-tests `https://ebee.lk/api/products?size=1`
- does **not** sync `/opt/ebee-core` git state, `.env`, compose files, or model files; do those manually when they change

The admin frontend deploys from `tharshan2001/Ebee_Admin` on every push to `main`: CI builds with relative
`/api` + `/ws`, then uploads `dist` to `/opt/ebee-core/frontend/dist`. The landing page deploys from
`tharshan2001/ebee-landing`: CI builds the static export and uploads `out` to `/opt/ebee-core/site/dist`.

Nginx config is baked into the image. When `nginx/` or compose mounts change, rebuild it manually:

```bash
cd /opt/ebee-core
git pull --ff-only origin main
docker compose up -d --build --force-recreate --no-deps nginx
```

If deploy fails, check the GitHub Actions Deploy run, then on VPS: `docker compose ps`, `docker compose logs --tail=100 app`.

## Deployment Commands

### Full Sync
Backend deploys automatically after CI. For a manual server-side sync:
```bash
cd /opt/ebee-core
git pull --ff-only origin main
docker compose up -d --force-recreate --no-deps app
docker compose up -d --build --force-recreate --no-deps nginx
```

### Backend Only
```bash
cd /opt/ebee-core
git pull --ff-only origin main
docker compose up -d --force-recreate --no-deps app
```

### Frontend Only
The admin deploys automatically from `Ebee_Admin`. Manual fallback:
```bash
cd /Users/antonabitharshan/sites/Ebee
git pull --ff-only origin main
npm ci
npm run build
rsync -a --delete dist/ root@129.121.117.178:/opt/ebee-core/frontend/dist/
```

The landing page deploys automatically from `ebee-landing`. Manual fallback:
```bash
cd /Users/antonabitharshan/sites/ebee-site
git pull --ff-only origin main
npm ci
npm run build
rsync -a --delete out/ root@129.121.117.178:/opt/ebee-core/site/dist/
```

### Restart All Services
```bash
cd /opt/ebee-core
docker compose restart
```

### Check Service Status
```bash
cd /opt/ebee-core
docker compose ps
curl -s -o /dev/null -w '%{http_code}' https://ebee.lk/
```

## Environment Variables

### Backend (.env at /opt/ebee-core/.env)
```
DRIVER_GPS_INTERVAL_MS=1000
DRIVER_GPS_MIN_ACCURACY=10
```
Note: Other secrets are stored in the existing .env file.

### Frontend build
```
VITE_API_URL=/api
VITE_WS_URL=/ws
```
The admin CI sets these automatically. Relative addresses keep the admin app on `admin.ebee.lk` without CORS
problems.

## Troubleshooting

### App Not Starting
```bash
docker compose logs app --tail 100
docker inspect -f '{{.State.Health.Status}}' ebee-core-app-1
```

### Deploy Failed with Container Name Conflict
The deploy workflow retries and removes stale `ebee-core-app-1`, but for manual recovery:
```bash
cd /opt/ebee-core
docker rm -f ebee-core-app-1 || true
docker compose up -d --force-recreate --no-deps app
docker inspect -f '{{.State.Health.Status}}' ebee-core-app-1
```

### Nginx Empty/403 Error
```bash
docker exec ebee-core-nginx-1 ls -la /usr/share/nginx/html/   # admin
docker exec ebee-core-nginx-1 ls -la /usr/share/nginx/site/    # landing
# If either is empty, redeploy that frontend. If config is stale:
cd /opt/ebee-core && docker compose up -d --build --force-recreate --no-deps nginx
```

### Build Fails (Test Compilation)
If Maven build fails on test compilation, modify Dockerfile:
```bash
sed -i 's/-DskipTests/-Dmaven.test.skip=true/' /opt/ebee-core/Dockerfile
docker compose build app
```

### Missing NPM Packages
```bash
cd /opt/Ebee && npm install <package-name>
```

## Health Checks
```bash
# Check all containers
docker compose ps

# Check app logs
docker compose logs app --tail 30

# Check nginx logs
docker compose logs nginx --tail 30

# Test API and both frontends
curl -s -o /dev/null -w '%{http_code}' https://ebee.lk/api/products?size=1
curl -s -o /dev/null -w '%{http_code}' https://ebee.lk/
curl -s -o /dev/null -w '%{http_code}' https://admin.ebee.lk/
curl -s -o /dev/null -w '%{http_code}' https://ebee.lk/llm/health
```

## Git Branches
- **Backend**: `main` at `/opt/ebee-core`
- **Admin**: `main` in `tharshan2001/Ebee_Admin`
- **Landing**: `main` in `tharshan2001/ebee-landing`
