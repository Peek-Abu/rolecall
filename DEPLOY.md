# Deploying rolecall to an Oracle Cloud "Always Free" VM

This runs the whole service (Spring Boot app + Postgres) via Docker Compose on a
free, always-on ARM VM. Because the VM never sleeps, rolecall's built-in
ingestion cron works with no external scheduler. Total cost: **$0**.

## Why this host

Oracle Cloud's Always Free tier includes up to **4 Ampere A1 (ARM) cores + 24 GB
RAM + 200 GB block storage**, always-on and non-expiring — enough to hold the
full job pool and run sweeps around the clock. The trade-off is a slightly clunky console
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

From here the **sweep cron (every 6h, 02:00/08:00/14:00/20:00 UTC) runs automatically** — no external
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

Over plain `http://`, the `X-Api-Key` header travels in cleartext. For anything
beyond a quick test, terminate HTTPS with the bundled **Caddy overlay**
(`docker-compose.caddy.yml` + `Caddyfile`), which gets an automatic, trusted
Let's Encrypt certificate. You just need a public hostname pointing at the VM.

### 1. Get a hostname (free option: DuckDNS)

1. Sign in at <https://www.duckdns.org> (GitHub/Google login).
2. Create a subdomain, e.g. `rolecall-you`, and set its IP to the VM's **public
   IP**. You now have `rolecall-you.duckdns.org` → VM.
   (Any hostname works — a domain you own with an `A` record is equally fine.)

### 2. Open 80 + 443, and close public 8080

HTTPS serves on 443; Let's Encrypt's HTTP-01 challenge needs 80. Since Caddy now
fronts the app, 8080 no longer needs to be reachable from the internet.

- **VCN security list:** add Ingress rules for TCP **80** and **443** (source
  `0.0.0.0/0`). **Remove** the earlier port-8080 ingress rule so the app is only
  reachable via HTTPS.
- **Host iptables** (same gotcha as step 2):

```bash
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 80  -j ACCEPT
sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 443 -j ACCEPT
sudo netfilter-persistent save
```

### 3. Set the domain and relaunch with the overlay

```bash
echo "ROLECALL_DOMAIN=rolecall-you.duckdns.org" >> .env

docker compose -f docker-compose.yml -f docker-compose.caddy.yml up -d --build
docker compose -f docker-compose.yml -f docker-compose.caddy.yml logs -f caddy
# watch for "certificate obtained successfully" — first issuance takes ~30s
```

### 4. Verify

```bash
curl -s https://rolecall-you.duckdns.org/actuator/health          # {"status":"UP",...}
curl -s -H "X-Api-Key: $KEY" "https://rolecall-you.duckdns.org/v1/jobs?include=react&pageSize=3"
```

Callers now use `https://rolecall-you.duckdns.org/v1/...` and the key travels
encrypted. From here on, always start the stack with **both** compose files (the
overlay is what runs Caddy). When you build the tracker's Discover view, it
should call rolecall **server-side only** so the key never reaches a browser.

## Optional: lock admin endpoints to your own IP

The API key guards everything under `/v1/**`. You can additionally restrict the
**admin** endpoints (`/v1/admin/stats`, `/boards`, `/ingest`) to the address you
actually operate from, so a leaked key can still read jobs but cannot mutate the
board pool or kick off sweeps.

Find your public IP, then add it to `.env` on the VM:

```bash
curl -s https://api.ipify.org        # run this on YOUR laptop, not the VM

# on the VM:
echo 'ROLECALL_ADMIN_ALLOWED_CIDRS=203.0.113.7' >> ~/rolecall/.env
docker compose -f docker-compose.yml -f docker-compose.caddy.yml up -d
```

Accepts a comma-separated mix of bare IPs and CIDR blocks
(`203.0.113.7,198.51.100.0/24`). Verify:

```bash
# from the allowed address -> 200
curl -s -H "X-Api-Key: $KEY" https://rolecall-you.duckdns.org/v1/admin/stats
# from anywhere else -> {"error":"forbidden"}
```

Two caveats worth knowing before you turn this on:

- **Home IPs usually rotate.** Most residential ISPs reassign your address every
  few days. If admin starts returning `forbidden`, re-check `api.ipify.org` and
  update the value — or use your ISP's `/24` if you'd rather not babysit it.
  Leave the variable unset to disable the check entirely.
- **Do not extend this to `/v1/jobs`.** That endpoint is called by the tracker's
  Convex action, from Convex's infrastructure — not from Vercel, and not from
  any address range you can predict or that Convex publishes. Allowlisting it
  would break Discover the moment Convex moved hosts. It stays key-plus-TLS.

The client IP comes from the **rightmost** `X-Forwarded-For` entry — the one
Caddy itself wrote. Anything to its left was sent by the caller and could be
forged, so trusting the leftmost entry would let anyone through by sending
`X-Forwarded-For: <an-allowed-ip>`. The Caddyfile additionally replaces the
header with the real peer address rather than appending to it.

This holds for one proxy hop. If you ever put a CDN or load balancer in front of
Caddy, revisit `AdminIpAllowlistInterceptor` before relying on the allowlist.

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
