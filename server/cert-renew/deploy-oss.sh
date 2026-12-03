#!/usr/bin/env bash
set -euo pipefail
umask 077

BASE='/opt/ztransfer-cert-renew'
OSSUTIL="$BASE/bin/ossutil"
ALIYUN="${ZT_ALIYUN_BIN:-/usr/local/bin/aliyun}"
PROFILE="${ZT_ALIYUN_PROFILE:-ztransfer-}"
OSS_CONFIG="$BASE/ossutil.conf"
SYNC_CONFIG="$BASE/sync-ossutil-config.js"
CANDIDATE_DIR="$BASE/candidate"
DEPLOYED_DIR="$BASE/deployed"
WORK_DIR="$BASE/work"
BUCKET='ztransfer-hk'
DOMAIN='apk.ztransfer.top'
TEST_URL='https://apk.ztransfer.top/ZTransfer.apk'

mkdir -p "$CANDIDATE_DIR" "$DEPLOYED_DIR" "$WORK_DIR"
chmod 700 "$BASE" "$CANDIDATE_DIR" "$DEPLOYED_DIR" "$WORK_DIR"

candidate_cert="$CANDIDATE_DIR/fullchain.pem"
candidate_key="$CANDIDATE_DIR/private.key"

fail() {
  echo "证书部署失败: $*" >&2
  exit 1
}

fingerprint() {
  openssl x509 -in "$1" -noout -fingerprint -sha256 \
    | cut -d= -f2 | tr -d ':\r\n' | tr '[:lower:]' '[:upper:]'
}

fingerprint_sha1() {
  openssl x509 -in "$1" -noout -fingerprint -sha1 \
    | cut -d= -f2 | tr -d ':\r\n' | tr '[:lower:]' '[:upper:]'
}

validate_pair() {
  local cert=$1 key=$2 cert_pub key_pub
  openssl x509 -in "$cert" -noout -checkend 86400 >/dev/null \
    || fail '候选证书无效或即将到期'
  openssl x509 -in "$cert" -noout -checkhost "$DOMAIN" >/dev/null \
    || fail '候选证书不包含目标域名'
  cert_pub="$(openssl x509 -in "$cert" -pubkey -noout \
    | openssl pkey -pubin -outform DER 2>/dev/null | sha256sum | cut -d' ' -f1)"
  key_pub="$(openssl pkey -in "$key" -pubout -outform DER 2>/dev/null \
    | sha256sum | cut -d' ' -f1)"
  [ -n "$cert_pub" ] && [ "$cert_pub" = "$key_pub" ] \
    || fail '证书与私钥不匹配'
}

put_certificate() {
  local cert=$1 key=$2 xml=$3
  {
    printf '%s\n' '<?xml version="1.0" encoding="UTF-8"?>'
    printf '%s\n' '<BucketCnameConfiguration><Cname>'
    printf '<Domain>%s</Domain>\n' "$DOMAIN"
    printf '%s\n' '<CertificateConfiguration><Certificate>'
    cat "$cert"
    printf '%s\n' '</Certificate><PrivateKey>'
    cat "$key"
    printf '%s\n' '</PrivateKey><Force>true</Force></CertificateConfiguration>'
    printf '%s\n' '</Cname></BucketCnameConfiguration>'
  } >"$xml"
  chmod 600 "$xml"

  "$OSSUTIL" --config-file "$OSS_CONFIG" api put-cname \
    --bucket "$BUCKET" \
    --cname-configuration "file://$xml" \
    --output-format json >/dev/null
}

oss_certificate_id() {
  local expected=$1
  "$OSSUTIL" --config-file "$OSS_CONFIG" api list-cname \
    --bucket "$BUCKET" --output-format json --quiet 2>/dev/null \
    | /opt/node/bin/node -e '
let input = "";
process.stdin.on("data", chunk => input += chunk);
process.stdin.on("end", () => {
  try {
    const result = JSON.parse(input);
    const bindings = Array.isArray(result.Cname) ? result.Cname : [result.Cname];
    const certificate = bindings.find(item => item?.Domain === "apk.ztransfer.top")?.Certificate;
    const actual = String(certificate && certificate.Fingerprint || "")
      .replace(/:/g, "").toUpperCase();
    if (certificate?.Status !== "Enabled" || actual !== process.argv[1]) {
      process.exitCode = 1;
      return;
    }
    process.stdout.write(String(certificate.CertId || ""));
  } catch (_) {
    process.exit(1);
  }
});
' "$expected"
}

wait_until_live() {
  local expected_sha256=$1 attempts=${2:-20} attempt live
  # 公网域名已指向 CDN，此处验证 CDN 边缘证书和下载地址。
  for attempt in $(seq 1 "$attempts"); do
    live="$(timeout 15 openssl s_client -connect "$DOMAIN:443" -servername "$DOMAIN" </dev/null 2>/dev/null \
      | openssl x509 -noout -fingerprint -sha256 2>/dev/null \
      | cut -d= -f2 | tr -d ':\r\n' | tr '[:lower:]' '[:upper:]' || true)"
    if [ "$live" = "$expected_sha256" ] \
      && curl -fsSI --max-time 12 "$TEST_URL" >/dev/null; then
      return 0
    fi
    if [ "$attempt" -lt "$attempts" ]; then sleep 10; fi
  done
  return 1
}

[ -x "$ALIYUN" ] || fail '找不到阿里云 CLI'
[ -x "$OSSUTIL" ] || fail '找不到 ossutil'
[ -s "$candidate_cert" ] || fail '找不到候选证书'
[ -s "$candidate_key" ] || fail '找不到候选私钥'
validate_pair "$candidate_cert" "$candidate_key"
/opt/node/bin/node "$SYNC_CONFIG" >/dev/null

candidate_fp="$(fingerprint "$candidate_cert")"
candidate_sha1="$(fingerprint_sha1 "$candidate_cert")"
candidate_xml="$WORK_DIR/candidate.xml"
trap 'rm -f "$WORK_DIR/candidate.xml"' EXIT

if ! cert_id="$(oss_certificate_id "$candidate_sha1")"; then
  echo '正在更新 OSS 自定义域名证书...'
  put_certificate "$candidate_cert" "$candidate_key" "$candidate_xml"
  for attempt in $(seq 1 12); do
    if cert_id="$(oss_certificate_id "$candidate_sha1")"; then break; fi
    sleep 5
  done
fi
[[ "$cert_id" =~ ^[0-9]+-(cn-hangzhou|ap-southeast-1)$ ]] \
  || fail 'OSS 控制面未返回可用于 CDN 的候选证书 ID'

if ! wait_until_live "$candidate_fp" 1; then
  "$ALIYUN" cdn SetCdnDomainSSLCertificate \
    --profile "$PROFILE" --DomainName "$DOMAIN" --SSLProtocol on \
    --CertType cas --CertId "${cert_id%%-*}" --CertRegion "${cert_id#*-}" >/dev/null \
    || fail 'CDN 证书绑定失败；下次任务会重试'
  wait_until_live "$candidate_fp" || fail 'CDN 尚未通过公网证书及 APK 下载地址验证；下次任务会重试'
fi

install -m 600 "$candidate_cert" "$DEPLOYED_DIR/cdn-verified-fullchain.pem.new"
mv -f "$DEPLOYED_DIR/cdn-verified-fullchain.pem.new" "$DEPLOYED_DIR/cdn-verified-fullchain.pem"
echo "OSS 和 CDN 证书均已通过验证，SHA-256 指纹: $candidate_fp"
