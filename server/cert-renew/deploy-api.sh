#!/usr/bin/env bash
set -euo pipefail
umask 077

DOMAIN='api.ztransfer.top'
SERVICE='ztransfer-license.service'
TLS_ROOT='/opt/ztransfer-api-tls'
CANDIDATE='/opt/ztransfer-cert-renew/api/candidate'
CERT="$CANDIDATE/fullchain.pem"
KEY="$CANDIDATE/private.key"
WORK=$(mktemp -d "$TLS_ROOT/.deploy.XXXXXXXX")
trap 'rm -rf -- "$WORK"' EXIT

fail() {
  echo "API 证书部署失败: $*" >&2
  exit 1
}

fingerprint() {
  openssl x509 -noout -fingerprint -sha256 "$@" | cut -d= -f2 | tr -d ':\r\n'
}

switch_link() {
  ln -s -- "$1" "$WORK/link"
  mv -Tf -- "$WORK/link" "$TLS_ROOT/$2"
}

live_matches() {
  local live health callback
  local curl_args=(--noproxy '*' --resolve "$DOMAIN:443:127.0.0.1" -fsS --max-time 5)
  live="$(timeout 8 openssl s_client -connect 127.0.0.1:443 -servername "$DOMAIN" \
    -verify_hostname "$DOMAIN" -verify_return_error </dev/null 2>/dev/null | fingerprint 2>/dev/null)" || return 1
  [ "$live" = "$1" ] || return 1
  health="$(curl "${curl_args[@]}" "https://$DOMAIN/healthz")" || return 1
  callback="$(curl "${curl_args[@]}" --data '' "https://$DOMAIN/pay/notify")" || return 1
  [ "$health" = '{"ok":true}' ] && [ "$callback" = success ]
}

wait_for_live() {
  for attempt in {1..8}; do
    if live_matches "$1"; then return 0; fi
    sleep 1
  done
  return 1
}

openssl x509 -in "$CERT" -noout -checkend 86400 >/dev/null || fail '候选证书无效或即将到期'
openssl verify -verify_hostname "$DOMAIN" -untrusted "$CERT" "$CERT" >/dev/null \
  || fail '证书链或 API 域名验证失败'
/opt/node/bin/node -e '
  const fs = require("node:fs");
  const { X509Certificate, createPrivateKey } = require("node:crypto");
  const cert = new X509Certificate(fs.readFileSync(process.argv[1]));
  if (cert.subjectAltName !== `DNS:${process.argv[3]}` ||
      !cert.checkPrivateKey(createPrivateKey(fs.readFileSync(process.argv[2])))) process.exit(1);
' "$CERT" "$KEY" "$DOMAIN" || fail '候选域名范围或私钥不匹配'

candidate_fp="$(fingerprint -in "$CERT")"
previous_fp="$(readlink "$TLS_ROOT/verified")"
[[ "$previous_fp" =~ ^[0-9A-F]{64}$ ]] && \
  [ "$previous_fp" = "$(fingerprint -in "$TLS_ROOT/verified/fullchain.pem")" ] \
  || fail '已验证证书的回退目标无效'

if [ ! -d "$TLS_ROOT/$candidate_fp" ]; then
  install -d -m 750 "$WORK/version"
  install -m 640 "$CERT" "$WORK/version/fullchain.pem"
  install -m 640 "$KEY" "$WORK/version/privkey.pem"
  mv -T -- "$WORK/version" "$TLS_ROOT/$candidate_fp"
fi

switch_link "$candidate_fp" current
if ! live_matches "$candidate_fp"; then
  if ! systemctl restart "$SERVICE" || ! wait_for_live "$candidate_fp"; then
    echo 'API 新证书未通过验证，恢复上一张已验证证书' >&2
    switch_link "$previous_fp" current
    systemctl restart "$SERVICE" && wait_for_live "$previous_fp" \
      || fail '回退后服务仍未通过验证'
    fail '已恢复上一张证书，下次定时任务会重试'
  fi
fi

switch_link "$candidate_fp" verified
echo "API 证书已部署并通过授权与支付回调探测，SHA-256 指纹: $candidate_fp"
