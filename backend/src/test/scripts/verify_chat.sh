#!/bin/sh
# Each scenario has its own Redis namespace. Only one may reap expired jobs from this database at a time.
set -eu
jar=${1:?Usage: sh src/test/scripts/verify_chat.sh APP_JAR}
: "${CHAT_H5_PLAYWRIGHT:?Set CHAT_H5_PLAYWRIGHT to the installed Playwright module}"
unset CHAT_TEST_CAPACITY CHAT_TEST_SSE_LOAD CHAT_TEST_WORKER_EXIT CHAT_TEST_COMPACTION CHAT_TEST_LOCAL_AUTH CHAT_TEST_INPUTS

smoke=src/test/scripts/chat_v13_smoke.py
python3 -u "$smoke" "$jar"
CHAT_TEST_WORKER_EXIT=1 python3 -u "$smoke" "$jar"
CHAT_TEST_COMPACTION=1 python3 -u "$smoke" "$jar"
CHAT_TEST_LOCAL_AUTH=1 CHAT_TEST_INPUTS=1 python3 -u "$smoke" "$jar"
