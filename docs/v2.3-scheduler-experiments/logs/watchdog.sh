#!/bin/bash
# restart any queue that is not running (after a container restart); queues are resumable
for q in queue queue2 queue3 queue4 queue5 queue6 queue7 queue8 queue9 queue10; do
  if ! pgrep -f "$q.sh" >/dev/null; then
    case $q in
      queue) grep -q QUEUE-DONE /home/claude/exp/queue.log 2>/dev/null || nohup /home/claude/exp/queue.sh >/dev/null 2>&1 & ;;
      queue2) grep -q QUEUE2-DONE /home/claude/exp/queue2.log 2>/dev/null || nohup /home/claude/exp/queue2.sh >/dev/null 2>&1 & ;;
      queue4) grep -q QUEUE4-DONE /home/claude/exp/queue4.log 2>/dev/null || nohup /home/claude/exp/queue4.sh >/dev/null 2>&1 & ;;
      queue5) grep -q QUEUE5-DONE /home/claude/exp/queue5.log 2>/dev/null || nohup /home/claude/exp/queue5.sh >/dev/null 2>&1 & ;;
      queue6) grep -q QUEUE6-DONE /home/claude/exp/queue6.log 2>/dev/null || nohup /home/claude/exp/queue6.sh >/dev/null 2>&1 & ;;
      queue7) grep -q QUEUE7-DONE /home/claude/exp/queue7.log 2>/dev/null || nohup /home/claude/exp/queue7.sh >/dev/null 2>&1 & ;;
      queue8) grep -q QUEUE8-DONE /home/claude/exp/queue8.log 2>/dev/null || nohup /home/claude/exp/queue8.sh >/dev/null 2>&1 & ;;
      queue9) grep -q QUEUE9-DONE /home/claude/exp/queue9.log 2>/dev/null || nohup /home/claude/exp/queue9.sh >/dev/null 2>&1 & ;;
      queue10) grep -q QUEUE10-DONE /home/claude/exp/queue10.log 2>/dev/null || nohup /home/claude/exp/queue10.sh >/dev/null 2>&1 & ;;
      queue3) grep -q QUEUE3-DONE /home/claude/exp/queue3.log 2>/dev/null || nohup /home/claude/exp/queue3.sh >/dev/null 2>&1 & ;;
    esac
  fi
done
pgrep -fa "queue|run_" | grep -v pgrep | head
