# demo.projectumall.com: 4D Planning demonstration stack

**Status: prepared for review, not deployed.** Nothing in this folder has been run on the VPS.

A separate Docker Compose project (`projectum-demo`). It shares nothing with production or staging:

| Item | Demo value | Staging, for comparison |
|---|---|---|
| Compose project | `projectum-demo` | `projectum-staging` |
| Containers | `projectum-demo-db`, `projectum-demo-backend`, `projectum-demo-frontend` | generated names |
| Networks | `projectum-demo-internal` (internal), `projectum-demo-edge` | `staging-*` |
| Volumes | `projectum-demo-postgres-data`, `projectum-demo-cad-models`, `projectum-demo-uploads`, `projectum-demo-backend-logs` | `projectum-staging_*` |
| Secrets | `/opt/projectum-demo/secrets/*` (generated fresh) | `/opt/projectum-staging/secrets/*` |
| Host port | `127.0.0.1:18090` | `127.0.0.1:18080` |
| Database | `projectum_demo` in its own PostgreSQL container | `projectum_staging` |
| Spring profiles | `staging,demo` | `staging` |
| 4D Planning | `PROJECTUM_4D_PLANNING_ENABLED=true` | off (default `false`) |
| E-mail | never sent (`APP_MAIL_DELIVERY_ENABLED=false`, no mail credentials) | IONOS |

All data is synthetic. It comprises the fictional organisation "Projectum Staging Demo", its accounts `*@projectum.example`, and the project `DEMO-4D-001` "Intralogistics Sorter Installation (fictional)". That project has a 28-row WBS whose dates are computed relative to the first start.

**Memory budget** (4 GB / 4 vCPU VPS, running alongside production and staging):

| Container | Memory | CPU |
|---|---|---|
| Database | 320 MB | 0.5 |
| Backend | 768 MB | 1.0 |
| Frontend | 96 MB | 0.5 |

That is about 1.2 GB at most. STEP files are parsed and meshed in the visitor's browser, not on the server. The server only stores the file, about 26 MB for the reference model, and the component tree, about 31k rows.

## Server layout

```
/opt/projectum-demo/
  backend/    git clone of Ercopac-Core, branch demo/4d-planning
  frontend/   git clone of Ercopac-UI,   branch demo/4d-planning
  secrets/    created by scripts/init-demo-secrets.sh (0700, never in git)
  .env        created from .env.example (0600)
```

## First start (after review and an explicit go)

```bash
sudo install -d -m 0755 /opt/projectum-demo && cd /opt/projectum-demo
git clone -b demo/4d-planning https://github.com/hamzatounsi/Ercopac-Core.git backend
git clone -b demo/4d-planning https://github.com/hamzatounsi/Ercopac-UI.git frontend

bash backend/deploy/demo/scripts/init-demo-secrets.sh   # fresh secrets + .env, starts nothing
nano .env                                                # review

cd /opt/projectum-demo/backend/deploy/demo
docker compose --env-file /opt/projectum-demo/.env -f compose.demo.yml build
docker compose --env-file /opt/projectum-demo/.env -f compose.demo.yml up -d
docker compose --env-file /opt/projectum-demo/.env -f compose.demo.yml ps
curl -fsS http://127.0.0.1:18090/healthz
```

Host nginx and TLS: install `nginx/projectum-demo.conf.example` as a **new** site. Do not touch the production or staging sites. Then run:

```bash
sudo cp nginx/projectum-demo.conf.example /etc/nginx/sites-available/projectum-demo.conf
# Before the certificate exists, temporarily keep only the port-80 server block.
sudo ln -s /etc/nginx/sites-available/projectum-demo.conf /etc/nginx/sites-enabled/
sudo nginx -t && sudo systemctl reload nginx
sudo certbot certonly --webroot -w /var/www/certbot -d demo.projectumall.com
# Restore the full file, then:
sudo nginx -t && sudo systemctl reload nginx
```

DNS: create an `A` record for `demo.projectumall.com` pointing to the VPS.

## Day-to-day

```bash
cd /opt/projectum-demo/backend/deploy/demo
C="docker compose --env-file /opt/projectum-demo/.env -f compose.demo.yml"
$C stop              # stop the demo only (data kept)
$C start             # start it again
$C logs -f backend   # follow backend logs
$C down              # remove containers, keep volumes
```

Updating to a new commit of the demo branches:

```bash
git -C /opt/projectum-demo/backend pull --ff-only
git -C /opt/projectum-demo/frontend pull --ff-only
$C build && $C up -d
```

Complete removal, which deletes all demo data and uploaded CAD files:

```bash
$C down -v
```

## Signing in

Every fictional account uses the generated password in `/opt/projectum-demo/secrets/demo_password`. For the 4D demo, use `project.manager@projectum.example`, which manages `DEMO-4D-001`. E-mail sign-in codes are skipped (`PROJECTUM_SKIP_EMAIL_2FA=true`). The backend only accepts that skip together with the `staging` profile and `PROJECTUM_DEPLOYMENT_ENV=staging`, which are both set here.

## Demo script

1. Sign in, open **Portfolio**, open project `DEMO-4D-001`, then click **3D Planning** in the Gantt header.
2. Click **Upload 3D model** and choose the client's STEP file. The reference sorter model takes about 30 to 60 s in a recent browser.
3. Select assemblies in the tree (Ctrl/Shift-click) or in the viewport, pick a Gantt task, then click **Assign**.
4. Switch to **Time-lapse** and press play. Not-started work is hidden, work in progress is orange, and installed work keeps its own colour.
5. Change a task's dates in the Gantt, then come back or click **Refresh schedule**: the time-lapse follows.

Never commit client CAD files. They exist only in the `projectum-demo-cad-models` volume.
