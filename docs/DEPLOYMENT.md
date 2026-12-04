# Deployment Guide

## VPS Information
- **IP**: (Ask user)
- **SSH**: `ssh root@<VPS_IP>` (password: (Ask user))
- **Location**: `/opt/ebee-core` (backend), `/opt/Ebee` (frontend)

## Services
| Service | Container | Port |
|---------|-----------|------|
| app | ebee-core-app | 8085 |
| nginx | ebee-core-nginx | 80, 443 |
| db | ebee-core-db | 5432 |
| redis | ebee-core-redis | 6379 |
| minio | ebee-core-minio | 9000, 9001 |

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

The frontend deploys from its own repo (`tharshan2001/Ebee_Admin`) on every push to `main`: CI builds `dist`, then uploads it to `/opt/ebee-core/frontend/dist`. The manual frontend commands below are a fallback.

If deploy fails, check the GitHub Actions Deploy run, then on VPS: `docker compose ps`, `docker compose logs --tail=100 app`.

## Deployment Commands

### Full Deployment (Backend + Frontend)
```bash
# 1. Backend - Pull, Build & Restart
cd /opt/ebee-core && git pull origin main && docker compose build app && docker compose up -d app

# 2. Frontend - Pull, set production URLs BEFORE build, build & deploy
cd /opt/Ebee
git pull --ff-only origin main
printf 'VITE_API_URL=https://ebee.lk/api\nVITE_WS_URL=https://ebee.lk/ws\n' > .env
npm install
npm run build
rm -rf /opt/ebee-core/frontend/dist && cp -r /opt/Ebee/dist /opt/ebee-core/frontend/

# 3. Restart Nginx
cd /opt/ebee-core && docker compose stop nginx && docker compose rm -f nginx && docker compose up -d
```

`git stash` must not be used for frontend pulls: `/opt/Ebee/.env` is tracked and locally modified with production
URLs. If `git pull --ff-only` fails because upstream changed `.env`, review the diff before merging.

### Backend Only
```bash
cd /opt/ebee-core
git pull origin main
docker compose build app
docker compose up -d --force-recreate --no-deps app
```

### Frontend Only
```bash
cd /opt/Ebee
git pull --ff-only origin main
printf 'VITE_API_URL=https://ebee.lk/api\nVITE_WS_URL=https://ebee.lk/ws\n' > .env
npm install
npm run build
rm -rf /opt/ebee-core/frontend/dist && cp -r /opt/Ebee/dist /opt/ebee-core/frontend/
cd /opt/ebee-core && docker compose stop nginx && docker compose rm -f nginx && docker compose up -d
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

### Frontend (.env at /opt/Ebee/.env)
```
VITE_API_URL=https://ebee.lk/api
VITE_WS_URL=https://ebee.lk/ws
```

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
docker exec ebee-core-nginx-1 ls -la /usr/share/nginx/html/
# If empty:
docker compose stop nginx && docker compose rm -f nginx && docker compose up -d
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

# Test API
curl -s -o /dev/null -w '%{http_code}' https://ebee.lk/api/profile
```

## Git Branches
- **Backend**: `main` at `/opt/ebee-core`
- **Frontend**: `main` at `/opt/Ebee`
