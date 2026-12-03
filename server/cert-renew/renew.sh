#!/usr/bin/env bash
set -euo pipefail
umask 077

BASE='/opt/ztransfer-cert-renew'
ACME="$BASE/acme/acme.sh"
ACME_HOME="$BASE/acme"
DOMAIN="${1:-apk.ztransfer.top}"
case "$DOMAIN" in
  apk.ztransfer.top)
    STATE="$BASE"
    DEPLOY="$BASE/deploy-oss.sh"
    VERIFIED="$BASE/deployed/cdn-verified-fullchain.pem"
    ;;
  api.ztransfer.top)
    STATE="$BASE/api"
    DEPLOY="$BASE/deploy-api.sh"
    VERIFIED='/opt/ztransfer-api-tls/verified/fullchain.pem'
    ;;
  *) echo "不支持续期域名: $DOMAIN" >&2; exit 2 ;;
esac
export ZT_CERT_DOMAIN="$DOMAIN"
CONFIG_HOME="$STATE/acme-config"
CERT_HOME="$STATE/acme-certs"
CANDIDATE="$STATE/candidate"
ACME_CERT="$CERT_HOME/$DOMAIN/fullchain.cer"

mkdir -p "$CONFIG_HOME" "$CERT_HOME" "$CANDIDATE"
chmod 700 "$STATE" "$CONFIG_HOME" "$CERT_HOME" "$CANDIDATE"

exec 9>"$STATE/renew.lock"
flock -n 9 || {
  echo '已有证书续期任务正在运行，跳过'
  exit 0
}

if [ "$DOMAIN" = apk.ztransfer.top ]; then
  /opt/node/bin/node "$BASE/sync-ossutil-config.js" >/dev/null
fi

common=(
  --home "$ACME_HOME"
  --config-home "$CONFIG_HOME"
  --cert-home "$CERT_HOME"
  --server letsencrypt
)

cron_status=0
if [ ! -s "$CERT_HOME/$DOMAIN/$DOMAIN.conf" ]; then
  echo '首次申请证书...'
  "$ACME" "${common[@]}" --issue \
    --dns dns_ali_cli \
    --dnssleep 60 \
    --keylength 2048 \
    -d "$DOMAIN"
else
  echo '检查证书续期窗口...'
  "$ACME" "${common[@]}" --cron || cron_status=$?
fi

# 已签发但尚未建立安装钩子时，从 ACME 存储恢复候选证书。
if [ -s "$ACME_CERT" ] && { [ ! -s "$CANDIDATE/fullchain.pem" ] || [ ! -s "$CANDIDATE/private.key" ]; }; then
  touch "$CANDIDATE/fullchain.pem" "$CANDIDATE/private.key"
  chmod 600 "$CANDIDATE/fullchain.pem" "$CANDIDATE/private.key"
  "$ACME" "${common[@]}" --install-cert -d "$DOMAIN" \
    --key-file "$CANDIDATE/private.key" \
    --fullchain-file "$CANDIDATE/fullchain.pem" \
    --reloadcmd "$DEPLOY"
elif [ -s "$CANDIDATE/fullchain.pem" ] && [ -s "$CANDIDATE/private.key" ]; then
  # 签发成功但部署失败时，后续定时检查继续部署同一候选证书。
  candidate_fp="$(openssl x509 -in "$CANDIDATE/fullchain.pem" -noout -fingerprint -sha256)"
  deployed_fp=''
  if [ -s "$VERIFIED" ]; then
    deployed_fp="$(openssl x509 -in "$VERIFIED" -noout -fingerprint -sha256)"
  fi
  if [ "$candidate_fp" != "$deployed_fp" ]; then
    echo "重新部署尚未验证的证书: $DOMAIN"
    "$DEPLOY"
    cron_status=0
  fi
fi

exit "$cron_status"
