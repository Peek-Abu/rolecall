# Deploying rolecall to an Oracle Cloud "Always Free" VM

This runs the whole service (Spring Boot app + Postgres) via Docker Compose on a
free, always-on ARM VM. Because the VM never sleeps, rolecall's built-in daily
ingestion cron works with no external scheduler. Total cost: **$0**.

## Why this host

Oracle Cloud's Always Free tier includes up to **4 Ampere A1 (ARM) cores + 24 GB
RAM + 200 GB block storage**, always-on and non-expiring — enough to hold the
full job pool and run the daily sweep. The trade-off is a slightly clunky console
and one firewall gotcha (documented below).

---

## 1. Provision the VM (Oracle Cloud console)

1. Create a free account at <https://www.oracle.com/cloud/free/>.
2. **Compute → Instances → Create instance.**
   - **Image:** Canonical Ubuntu 22.04 (aarch64/ARM).
   - **Shape:** `VM.Standard.A1.Flex` (Ampere ARM — the "Always Free eligible"
     one). Give it **2 OCPU / 12 GB RAM** (well within the free allotment; plenty
     for the Maven build + Postgres).
   - **SSH keys:** upload your public key (`~/.ssh/id_ed25519.pub`). Save the
     private key.
   - Create, and note the **public IP**.
3. **Open port 8080 in the virtual network** (so the API is reachable):
   - Networking → your instance's **VCN → Security Lists → default** → **Add
     Ingress Rule**: Source `0.0.0.0/0` (or your IP for tighter access), IP
     Protocol TCP, Destination port `8080`.

## 2. SSH in and install Docker

```bash
ssh ubuntu@<PUBLIC_IP>

# Docker Engine + compose plugin
curl -fsSL https://get.docker.com | sudo sh
sudo usermod -aG docker $USER && newgrp docker   # run docker without sudo
docker version && docker compose version
```

### ⚠️ The Oracle firewall gotcha (do this or nothing is reachable)

Oracle's Ubuntu images ship with a host iptables policy that **drops inbound
traffic even after you open the VCN security list**. Add and persist an ACCEPT
for 8080:

```bash
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 8080 -j ACCEPT
sudo netfilter-persistent save    # persists across reboots
```

(If `netfilter-persistent` is missing: `sudo apt-get install -y iptables-persistent`.)

## 3. Get the code onto the VM

After you've pushed rolecall to GitHub:

```bash
git clone https://github.com/<you>/rolecall.git
cd rolecall
```

(Or `scp -r` the folder up if you haven't pushed yet.)

## 4. Set secrets

Create a `.env` file next to `docker-compose.yml` — Compose reads it
automatically. **Never commit this file.**

```bash
cat > .env <<EOF
ROLECALL_API_KEY=$(openssl rand -hex 32)
DB_PASSWORD=$(openssl rand -hex 24)
EOF
cat .env    # copy the API key somewhere safe — you'll need it to call the API
```

The app **fails to start** if `ROLECALL_API_KEY` is blank, so this step is
required. Postgres is bound to `127.0.0.1` in the compose file, so it is never
exposed to the internet regardless of the firewall.

## 5. Launch

```bash
docker compose up -d --build
```

First build downloads Maven dependencies and compiles inside the container
(a few minutes on ARM). Watch it come up:

```bash
docker compose logs -f rolecall     # Ctrl-C once you see "Started RolecallApplication"
```

## 6. Verify

```bash
# on the VM
curl -s localhost:8080/actuator/health

# from your laptop (proves the firewall + security list are right)
curl -s http://<PUBLIC_IP>:8080/actuator/health
```

Both should return `{"status":"UP",...}`. It auto-seeds the 38 verified boards on
first boot (`ROLECALL_SEED_ENABLED=true`).

## 7. First ingest + check stats

```bash
KEY=$(grep ROLECALL_API_KEY .env | cut -d= -f2)
curl -s -X POST -H "X-Api-Key: $KEY" localhost:8080/v1/admin/ingest      # -> {"status":"started"}
sleep 30
curl -s -H "X-Api-Key: $KEY" localhost:8080/v1/admin/stats               # board/job counts
curl -s -H "X-Api-Key: $KEY" "localhost:8080/v1/jobs?include=react&pageSize=3"
```

From here the **daily cron (11:00 UTC) runs automatically** — no external
scheduler needed, because the VM stays on.

## 8. (Optional) Load a larger board pool

The committed `seed-boards.csv` ships 38 verified companies. To grow the pool,
add rows to `seed-boards.csv` and re-run with seeding on, or POST tokens to
`/v1/admin/boards`. If you import a community token directory, **check its
license first** (many are CC BY-NC 4.0 — fine for personal, non-commercial use,
but don't commit that data to a public repo and don't run a commercial service
on it). rolecall auto-prunes dead tokens (5 consecutive failures → `DEAD`).

---

## Recommended: put TLS in front (so the API key isn't sent in cleartext)

For anything beyond testing, terminate HTTPS with a reverse proxy. Caddy does
automatic Let's Encrypt certs if you point a domain at the VM:

1. Open port 443 in the VCN security list + host iptables (same as step 2, port
   443, and 80 for the ACME challenge).
2. Add a Caddy service (needs a DNS record for `rolecall.yourdomain.com` → VM IP):

```bash
# Caddyfile
rolecall.yourdomain.com {
    reverse_proxy localhost:8080
}
```

Then callers use `https://rolecall.yourdomain.com/v1/...` and the key travels
encrypted. (When you build the tracker's Discover view, it should call rolecall
**server-side only** so the key never reaches a browser.)

## Operating it

| Task | Command |
|---|---|
| Logs | `docker compose logs -f rolecall` |
| Restart | `docker compose restart rolecall` |
| Update to latest code | `git pull && docker compose up -d --build` |
| DB shell | `docker compose exec postgres psql -U rolecall -d rolecall` |
| Stop everything | `docker compose down` (data persists in the `pgdata` volume) |

The `restart: unless-stopped` policy means both containers come back on their own
after a VM reboot, so the cron keeps running unattended.
