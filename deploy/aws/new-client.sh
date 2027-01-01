#!/bin/bash
# Set up a client and its first administrator. Run it in AWS CloudShell: bash new-client.sh [test|live]
# The password is made here and shown only on this screen. AWS gets its hash.
set -euo pipefail
export AWS_DEFAULT_REGION=ap-southeast-2 AWS_PAGER=
stack="Duress-${1:-test}"
run=$(aws cloudformation describe-stacks --stack-name "$stack" --output text \
  --query "Stacks[0].Outputs[?OutputKey=='RunCommand'].OutputValue")

echo "New client on $stack"
read -rp 'Client code, 3 to 20 letters or digits: ' CODE
read -rp 'Client name: ' NAME
read -rp "Administrator's name: " ADMIN
read -rp "Administrator's email: " EMAIL
read -rp 'Time zone [Australia/Sydney]: ' ZONE
export CODE NAME ADMIN EMAIL ZONE="${ZONE:-Australia/Sydney}"

# The same as `make-password` (server/src/passwords.ts), which needs a newer Node than CloudShell may have.
made=$(node -e '
const { randomBytes, randomInt, scryptSync } = require("node:crypto");
const letters = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const password = Array.from({ length: 16 }, () => letters[randomInt(letters.length)]).join("");
const salt = randomBytes(16).toString("hex");
const { CODE, NAME, ADMIN, EMAIL, ZONE } = process.env;
const command = ["node", "src/cli.ts", "create-client", `--code=${CODE}`, `--name=${NAME}`, `--time-zone=${ZONE}`,
  `--admin-email=${EMAIL}`, `--admin-name=${ADMIN}`, `--admin-hash=${salt}:${scryptSync(password, salt, 64).toString("hex")}`];
console.log(password + "\n" + JSON.stringify({ containerOverrides: [{ name: "web", command }] }));
')
overrides=${made#*$'\n'}

echo
echo "Temporary password: ${made%%$'\n'*}"
echo 'Write it down now. It works once this says "Created".'
echo 'Working, about a minute...'
# The stack's own command, with this one in place of its example.
task=$(eval "${run%% --overrides *} --overrides \"\$overrides\" --query 'tasks[0].taskArn' --output text")
[ "$task" != None ] || { echo 'AWS did not start the task. Nothing was made.'; exit 1; }
cluster=$(sed -E 's/.*--cluster ([^ ]+).*/\1/' <<< "$run")
aws ecs wait tasks-stopped --cluster "$cluster" --tasks "$task"
read -r definition code < <(aws ecs describe-tasks --cluster "$cluster" --tasks "$task" --output text \
  --query 'tasks[0].[taskDefinitionArn, containers[0].exitCode]')
group=$(aws ecs describe-task-definition --task-definition "$definition" --output text \
  --query 'taskDefinition.containerDefinitions[0].logConfiguration.options."awslogs-group"')
aws logs get-log-events --log-group-name "$group" --log-stream-name "duress/web/${task##*/}" --query 'events[].message' --output text
[ "$code" = 0 ] || { echo 'It did not work, so the password above is no use.'; exit 1; }
