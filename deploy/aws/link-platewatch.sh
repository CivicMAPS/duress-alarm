#!/bin/bash
# Let a client link to PlateWatch and make the link's key. Run it in AWS CloudShell: bash link-platewatch.sh [test|live]
# The key stays sealed in the database. This shows only its hash, in the command for the PlateWatch server.
# Running it again makes a new key: the link then stops until PlateWatch has the new hash.
set -euo pipefail
export AWS_DEFAULT_REGION=ap-southeast-2 AWS_PAGER=
stack="Duress-${1:-test}"
run=$(aws cloudformation describe-stacks --stack-name "$stack" --output text \
  --query "Stacks[0].Outputs[?OutputKey=='RunCommand'].OutputValue")
cluster=$(sed -E 's/.*--cluster ([^ ]+).*/\1/' <<< "$run")

echo "Link a client on $stack to PlateWatch"
read -rp 'Client code in Duress Alarm: ' CODE
read -rp 'PlateWatch address, without https:// : ' HOST
read -rp 'Council code in PlateWatch: ' COUNCIL
read -rp 'Branch key in PlateWatch: ' BRANCH
for answer in "$CODE" "$HOST" "$COUNCIL" "$BRANCH"; do
  [[ $answer =~ ^[A-Za-z0-9.-]+$ ]] || { echo "\"$answer\" cannot be right. Use only letters, digits, dots and dashes."; exit 1; }
done

# Runs one of the server's commands (server/README.md) as a task, and shows what it says.
server() {
  local overrides task definition code group
  overrides=$(printf ',"%s"' "$@")
  overrides="{\"containerOverrides\":[{\"name\":\"web\",\"command\":[\"node\",\"src/cli.ts\"$overrides]}]}"
  # The stack's own command, with this one in place of its example.
  task=$(eval "${run%% --overrides *} --overrides \"\$overrides\" --query 'tasks[0].taskArn' --output text")
  [ "$task" != None ] || { echo 'AWS did not start the task.'; exit 1; }
  aws ecs wait tasks-stopped --cluster "$cluster" --tasks "$task"
  read -r definition code < <(aws ecs describe-tasks --cluster "$cluster" --tasks "$task" --output text \
    --query 'tasks[0].[taskDefinitionArn, containers[0].exitCode]')
  group=$(aws ecs describe-task-definition --task-definition "$definition" --output text \
    --query 'taskDefinition.containerDefinitions[0].logConfiguration.options."awslogs-group"')
  aws logs get-log-events --log-group-name "$group" --log-stream-name "duress/web/${task##*/}" --query 'events[].message' --output text
  [ "$code" = 0 ] || { echo "It did not work: $1."; exit 1; }
}

echo 'Working, about two minutes...'
server set-client "--code=$CODE" --platewatch=on
server link-platewatch "--code=$CODE" "--url=https://$HOST/api/duress-link/$COUNCIL/$BRANCH"
