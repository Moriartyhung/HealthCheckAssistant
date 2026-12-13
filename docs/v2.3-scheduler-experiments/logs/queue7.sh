#!/bin/bash
cd /home/claude/hca
export PYTHONPATH=/home/claude/rt/scheduler-prototype/src:scheduler-offline:scheduler-v23
while ! grep -q QUEUE6-DONE /home/claude/exp/queue6.log 2>/dev/null; do sleep 30; done
python3 scheduler-v23/experiments/run_pareto.py /home/claude/exp/res-pareto.jsonl >> /home/claude/exp/queue7.log 2>&1
echo QUEUE7-DONE >> /home/claude/exp/queue7.log
