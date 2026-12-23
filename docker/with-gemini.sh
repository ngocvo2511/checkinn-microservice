#!/usr/bin/env bash
# Asks for the Gemini key and runs a command, or an interactive shell, that has it. The key is never printed or written to a file.
#   docker/with-gemini.sh                    open a shell with the key; "exit" forgets it
#   docker/with-gemini.sh <command> [args]   run one command with the key
#   docker/with-gemini.sh --eval [command]   also set the fixed limits the live evaluation needs
set -euo pipefail

MODEL=gemini-3.5-flash-lite
ATTESTATIONS=(AGENT_GEMINI_MODEL_VERIFICATION AGENT_GEMINI_ACCOUNT_REGION_FREE_TIER_VERIFICATION AGENT_GEMINI_DATA_TERMS_VERIFICATION
    AGENT_GEMINI_QUOTA_BILLING_VERIFICATION AGENT_GEMINI_TRANSPORT_ACCEPTANCE)

evaluation=false
if [[ ${1:-} == --eval ]]; then evaluation=true; shift; fi
if [[ ! -t 0 ]]; then echo "Hãy chạy script này trong terminal để nhập key." >&2; exit 2; fi

if [[ -z ${GEMINI_API_KEY:-} ]]; then
    read -rsp "Dán GEMINI_API_KEY rồi nhấn Enter (chữ không hiện ra): " GEMINI_API_KEY
    echo
fi
GEMINI_API_KEY=${GEMINI_API_KEY//[[:space:]]/}
if [[ ! $GEMINI_API_KEY =~ ^[A-Za-z0-9._-]{20,200}$ ]]; then echo "Đây không giống một key Gemini; chưa chạy gì." >&2; exit 1; fi
export GEMINI_API_KEY

confirmed=true
for name in "${ATTESTATIONS[@]}"; do [[ ${!name:-} == VERIFIED ]] || confirmed=false; done
if ! $confirmed; then
    cat <<TEXT

Bạn cần tự xác nhận 5 điều:
  1. Model $MODEL dùng được với key này.
  2. Tài khoản và khu vực của bạn được dùng free tier.
  3. Bạn chấp nhận điều khoản dữ liệu của Google. Tin nhắn chat được gửi cho Gemini; số điện thoại và email bị che trước.
  4. Bạn đã xem hạn mức và tình trạng thanh toán của tài khoản.
  5. Bạn chấp nhận gửi yêu cầu thật ra ngoài.
TEXT
    read -rp "Gõ VERIFIED để xác nhận cả 5: " answer
    if [[ $answer != VERIFIED ]]; then echo "Chưa xác nhận; chưa chạy gì." >&2; exit 1; fi
    for name in "${ATTESTATIONS[@]}"; do export "$name=VERIFIED"; done
fi

if $evaluation; then
    export AGENT_GEMINI_LIVE_ENABLED=true AGENT_GEMINI_SYNTHETIC_ONLY=true AGENT_GEMINI_REVIEWED_MODEL_ID=$MODEL \
        AGENT_GEMINI_MAX_INPUT_TOKENS=32768 AGENT_GEMINI_MAX_OUTPUT_TOKENS=1024 AGENT_GEMINI_MAX_RUN_REQUESTS=1 \
        AGENT_GEMINI_MAX_PROCESS_REQUESTS=60 AGENT_GEMINI_MAX_CONCURRENT_REQUESTS=1 AGENT_GEMINI_MAX_EXPOSURE_USD=1 \
        AGENT_GEMINI_INPUT_USD_PER_MILLION_UPPER_BOUND=0.30 AGENT_GEMINI_OUTPUT_USD_PER_MILLION_UPPER_BOUND=2.50
fi

if (($#)); then exec "$@"; fi
echo "Đã mở shell có key. Gõ exit khi xong để xóa key khỏi phiên."
exec "${SHELL:-bash}" -i
