#!/bin/sh
set -eu

OUT_FILE="${NGINX_REAL_IP_OUT_FILE:-/etc/nginx/conf.d/00-real-ip.conf}"
RAW_CIDRS="${NGINX_TRUSTED_PROXY_CIDRS:-}"
REQUIRE_CIDRS="$(printf '%s' "${NGINX_REQUIRE_TRUSTED_PROXY_CIDRS:-false}" | tr 'A-F' 'a-f')"
TRUST_CLOUDFLARE="$(printf '%s' "${NGINX_TRUST_CLOUDFLARE_IPS:-false}" | tr 'A-F' 'a-f')"

# Official Cloudflare edge CIDR ranges (15 IPv4 + 7 IPv6) for shared-server / CDN
# deployments without Cloudflare dashboard Transform Rule access. Combined with
# NGINX_TRUSTED_PROXY_CIDRS (e.g. 172.30.249.1/32 for Host Nginx over public_ingress)
# and real_ip_recursive on, Nginx unwraps Host Nginx -> Cloudflare -> Visitor IP.
CLOUDFLARE_IPV4_CIDRS="173.245.48.0/20,103.21.244.0/22,103.22.200.0/22,103.31.4.0/22,141.101.64.0/18,108.162.192.0/18,190.93.240.0/20,188.114.96.0/20,197.234.240.0/22,198.41.128.0/17,162.158.0.0/15,104.16.0.0/13,104.24.0.0/14,172.64.0.0/13,131.0.72.0/22"
CLOUDFLARE_IPV6_CIDRS="2400:cb00::/32,2606:4700::/32,2803:f800::/32,2405:b500::/32,2405:8100::/32,2a06:98c0::/29,2c0f:f248::/32"

trim() {
    printf '%s' "$1" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//'
}

is_truthy() {
    case "$1" in
        "true" | "1" | "yes" | "on") return 0 ;;
        *) return 1 ;;
    esac
}

write_disabled_conf() {
    mkdir -p "$(dirname "$OUT_FILE")"
    cat > "$OUT_FILE" <<'EOF'
# NGINX_TRUSTED_PROXY_CIDRS is empty; standalone Nginx never trusts client-supplied X-Forwarded-For.
EOF
}

TRIMMED_RAW="$(trim "$RAW_CIDRS")"
if [ -z "$TRIMMED_RAW" ] && ! is_truthy "$TRUST_CLOUDFLARE"; then
    if is_truthy "$REQUIRE_CIDRS"; then
        echo "[15-configure-real-ip] ERROR: NGINX_TRUSTED_PROXY_CIDRS must be set when NGINX_REQUIRE_TRUSTED_PROXY_CIDRS=true (e.g. 172.30.249.1/32 for Host Nginx on public_ingress, optionally with NGINX_TRUST_CLOUDFLARE_IPS=true; set NGINX_REQUIRE_TRUSTED_PROXY_CIDRS=false only when frontend terminates direct client TCP without an upstream proxy)." >&2
        exit 1
    fi
    write_disabled_conf
    echo "[15-configure-real-ip] INFO: NGINX_TRUSTED_PROXY_CIDRS is empty; real_ip module disabled (direct client TCP mode)."
    exit 0
fi

if [ -z "$TRIMMED_RAW" ] && is_truthy "$TRUST_CLOUDFLARE"; then
    echo "[15-configure-real-ip] WARN: NGINX_TRUST_CLOUDFLARE_IPS=true with empty NGINX_TRUSTED_PROXY_CIDRS. If a host reverse proxy forwards to Docker bridge, also set NGINX_TRUSTED_PROXY_CIDRS=172.30.249.1/32 so real_ip_recursive unwraps the host hop first." >&2
fi

EFFECTIVE_CIDRS="$TRIMMED_RAW"
if is_truthy "$TRUST_CLOUDFLARE"; then
    if [ -n "$EFFECTIVE_CIDRS" ]; then
        EFFECTIVE_CIDRS="${EFFECTIVE_CIDRS},${CLOUDFLARE_IPV4_CIDRS},${CLOUDFLARE_IPV6_CIDRS}"
    else
        EFFECTIVE_CIDRS="${CLOUDFLARE_IPV4_CIDRS},${CLOUDFLARE_IPV6_CIDRS}"
    fi
fi

is_valid_ipv4() {
    ip="$1"
    case "$ip" in
        *[!0-9.]* | "" | .* | *. | *..*) return 1 ;;
    esac
    old_ifs="$IFS"
    IFS='.'
    # shellcheck disable=SC2086
    set -- $ip
    IFS="$old_ifs"
    [ "$#" -eq 4 ] || return 1
    for octet in "$1" "$2" "$3" "$4"; do
        [ -n "$octet" ] || return 1
        [ "$octet" -ge 0 ] 2>/dev/null && [ "$octet" -le 255 ] 2>/dev/null || return 1
    done
    return 0
}

is_valid_ipv6() {
    ip="$1"
    case "$ip" in
        *[!0-9a-fA-F:]* | "" | *:::*) return 1 ;;
        *:*) return 0 ;;
        *) return 1 ;;
    esac
}

validate_cidr() {
    cidr="$1"
    lower="$(printf '%s' "$cidr" | tr 'A-F' 'a-f')"
    case "$lower" in
        "0.0.0.0/0" | "::/0" | "0:0:0:0:0:0:0:0/0" | "0.0.0.0" | "::" | "0:0:0:0:0:0:0:0" | *"*"* | *"/0")
            echo "[15-configure-real-ip] ERROR: Wildcard or /0 trusted proxy CIDR '$cidr' is forbidden." >&2
            return 1
            ;;
    esac

    case "$cidr" in
        *[!0-9a-fA-F:./]*)
            echo "[15-configure-real-ip] ERROR: Invalid characters in NGINX_TRUSTED_PROXY_CIDRS entry '$cidr'." >&2
            return 1
            ;;
        */*/*)
            echo "[15-configure-real-ip] ERROR: Malformed CIDR '$cidr'." >&2
            return 1
            ;;
        */*)
            addr="${cidr%/*}"
            prefix="${cidr#*/}"
            case "$prefix" in
                "" | *[!0-9]*)
                    echo "[15-configure-real-ip] ERROR: Non-numeric prefix length in '$cidr'." >&2
                    return 1
                    ;;
            esac
            if is_valid_ipv4 "$addr"; then
                if [ "$prefix" -lt 1 ] || [ "$prefix" -gt 32 ]; then
                    echo "[15-configure-real-ip] ERROR: IPv4 prefix out of range (1..32) in '$cidr'." >&2
                    return 1
                fi
                return 0
            elif is_valid_ipv6 "$addr"; then
                if [ "$prefix" -lt 1 ] || [ "$prefix" -gt 128 ]; then
                    echo "[15-configure-real-ip] ERROR: IPv6 prefix out of range (1..128) in '$cidr'." >&2
                    return 1
                fi
                return 0
            else
                echo "[15-configure-real-ip] ERROR: Invalid IP address in CIDR '$cidr'." >&2
                return 1
            fi
            ;;
        *)
            if is_valid_ipv4 "$cidr" || is_valid_ipv6 "$cidr"; then
                return 0
            fi
            echo "[15-configure-real-ip] ERROR: Invalid IP literal '$cidr'." >&2
            return 1
            ;;
    esac
}

mkdir -p "$(dirname "$OUT_FILE")"
TMP_FILE="${OUT_FILE}.tmp"
cat > "$TMP_FILE" <<'EOF'
# Generated by 15-configure-real-ip.sh from NGINX_TRUSTED_PROXY_CIDRS and NGINX_TRUST_CLOUDFLARE_IPS.
EOF

COUNT=0
NON_LOOPBACK_COUNT=0
SEEN=" "
OLD_IFS="$IFS"
IFS=','
# shellcheck disable=SC2086
set -- $EFFECTIVE_CIDRS
IFS="$OLD_IFS"

for raw_item in "$@"; do
    item="$(trim "$raw_item")"
    [ -n "$item" ] || continue
    validate_cidr "$item"
    lower_item="$(printf '%s' "$item" | tr 'A-F' 'a-f')"
    case "$SEEN" in
        *" $lower_item "*) continue ;;
    esac
    SEEN="${SEEN}${lower_item} "
    printf 'set_real_ip_from %s;\n' "$item" >> "$TMP_FILE"
    COUNT=$((COUNT + 1))
    case "$lower_item" in
        "127.0.0.1" | "127.0.0.1/32" | "::1" | "::1/128") ;;
        *) NON_LOOPBACK_COUNT=$((NON_LOOPBACK_COUNT + 1)) ;;
    esac
done

if [ "$COUNT" -eq 0 ]; then
    rm -f "$TMP_FILE"
    if is_truthy "$REQUIRE_CIDRS"; then
        echo "[15-configure-real-ip] ERROR: No valid CIDRs remained in NGINX_TRUSTED_PROXY_CIDRS while NGINX_REQUIRE_TRUSTED_PROXY_CIDRS=true." >&2
        exit 1
    fi
    write_disabled_conf
    exit 0
fi

if [ "$NON_LOOPBACK_COUNT" -eq 0 ]; then
    echo "[15-configure-real-ip] WARN: NGINX_TRUSTED_PROXY_CIDRS contains only container loopback ($RAW_CIDRS). Host-published Docker bridge ports arrive from the bridge gateway IP (e.g. 172.30.249.1/32), not 127.0.0.1!" >&2
fi

cat >> "$TMP_FILE" <<'EOF'
real_ip_header X-Forwarded-For;
real_ip_recursive on;
EOF

mv "$TMP_FILE" "$OUT_FILE"
echo "[15-configure-real-ip] INFO: Enabled real_ip_header X-Forwarded-For (recursive) for $COUNT trusted proxy CIDR(s)."
