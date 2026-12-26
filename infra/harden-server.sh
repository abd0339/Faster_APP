#!/usr/bin/env bash
# One-time server setup: swap, SSH key-only login, fail2ban, firewall, updates.
# Safe to run again. Run as root on the VPS:
#   bash /opt/faster-app/infra/harden-server.sh
# Before running: make sure you can log in with your SSH key.
set -euo pipefail

if [ ! -s /root/.ssh/authorized_keys ]; then
    echo "No SSH key in /root/.ssh/authorized_keys. Stopping, so you are not locked out."
    exit 1
fi

# ── 2 GB swap: a safety net if memory runs out ──
if ! swapon --show | grep -q /swapfile; then
    fallocate -l 2G /swapfile
    chmod 600 /swapfile
    mkswap /swapfile >/dev/null
    swapon /swapfile
    grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
echo 'vm.swappiness=10' > /etc/sysctl.d/99-swap.conf
sysctl -q -p /etc/sysctl.d/99-swap.conf

# ── SSH: keys only, no passwords ──
# 00- so it is read first: in sshd the first value wins.
cat > /etc/ssh/sshd_config.d/00-hardening.conf <<'EOF'
PasswordAuthentication no
KbdInteractiveAuthentication no
PermitRootLogin prohibit-password
MaxAuthTries 3
EOF
sshd -t
systemctl reload ssh

# ── fail2ban: blocks addresses that keep failing to log in ──
apt-get update -qq
DEBIAN_FRONTEND=noninteractive apt-get install -y -qq fail2ban ufw unattended-upgrades >/dev/null
cat > /etc/fail2ban/jail.d/sshd.local <<'EOF'
[sshd]
enabled = true
backend = systemd
maxretry = 5
findtime = 10m
bantime = 1h
EOF
systemctl enable --now fail2ban >/dev/null 2>&1
systemctl restart fail2ban

# ── Firewall: only SSH and the website ──
# Docker opens 80 and 443 by itself; this closes everything else.
ufw default deny incoming >/dev/null
ufw default allow outgoing >/dev/null
# The port SSH really uses, so you are not locked out.
for port in $(sshd -T | awk '/^port /{print $2}'); do
    ufw allow "$port/tcp" >/dev/null
done
ufw allow 80/tcp >/dev/null
ufw allow 443/tcp >/dev/null
ufw --force enable >/dev/null

# ── Security updates of the system, every night by themselves ──
# Not Docker and its images: those change only when you decide.
cat > /etc/apt/apt.conf.d/20auto-upgrades <<'EOF'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
EOF

echo "Done."
sshd -T | grep -E '^(passwordauthentication|permitrootlogin) '
swapon --show
ufw status
