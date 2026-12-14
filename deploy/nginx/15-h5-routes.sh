#!/bin/sh
set -eu

# Only literal path segments may enter the HTML and nginx templates.
case "$PLATFORM_API_PREFIX" in
    ''|*[!a-z0-9/-]*|*//*|*/) echo "Invalid API prefix" >&2; exit 1 ;;
    /*) ;;
    *) echo "Expected an absolute API path" >&2; exit 1 ;;
esac
for segment in "$PLATFORM_API_MODULES_CHAT" "$PLATFORM_API_MODULES_USER"; do
    case "$segment" in
        ''|*[!a-z0-9-]*) echo "Invalid API module" >&2; exit 1 ;;
    esac
done

# Only the immediate HTTPS proxy may supply the client address. Never trust a whole network by default.
proxy=${H5_TRUSTED_PROXY:-}
case "$proxy" in
    '') ;;
    *[!0-9a-fA-F.:]*) echo "Expected one trusted proxy IP" >&2; exit 1 ;;
    *:*:*) ;;
    *[!0-9.]*) echo "Expected one trusted proxy IP" >&2; exit 1 ;;
    *.*.*.*) ;;
    *) echo "Expected one trusted proxy IP" >&2; exit 1 ;;
esac
if [ -n "${H5_PROXY_FILE:-}" ]; then
    : > "$H5_PROXY_FILE"
    if [ -n "$proxy" ]; then
        printf 'set_real_ip_from %s;\n' "$proxy" > "$H5_PROXY_FILE"
    fi
fi

template=${H5_TEMPLATE:-/etc/nginx/chat.html}
index=${H5_INDEX:-/usr/share/nginx/html/chat/index.html}
# Keep one prior build for lazy imports. Restarting the same image must not evict it.
if [ -n "${H5_ASSET_STORE:-}" ]; then
    cd "$H5_ASSET_STORE"
    if ! cmp -s "$template" current/index.html; then
        # A previous startup may have stopped in the middle of a copy.
        rm -rf next/chat/assets
        mkdir -p next/chat
        cp -R "$(dirname "$index")/assets" next/chat/
        cp "$template" next/index.html
        if [ -d current ]; then
            rm -rf previous
            mv current previous
        fi
        mv next current
    fi
fi

chat="$PLATFORM_API_PREFIX/$PLATFORM_API_MODULES_CHAT/h5"
auth="$PLATFORM_API_PREFIX/$PLATFORM_API_MODULES_USER/h5"
sed "s|data-h5-routes|data-chat-api=\"$chat\" data-auth-api=\"$auth\"|" \
    "$template" > "$index"
