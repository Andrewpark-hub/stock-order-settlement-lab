#!/bin/sh
# 측정 사이에 표를 비운다. 체결 통보 소비자가 아직 쓰는 중이면 잠금이 엇갈리니 될 때까지 다시 한다.
sleep 3
until docker exec loadtest-postgres-1 psql -q -U stock -d stock -c "truncate orders, executions, outbox_events, execution_notices, audit_logs, holdings, accounts, stocks restart identity cascade" >/dev/null 2>&1; do sleep 1; done
