#!/bin/bash
# Once per AWS account: lets GitHub deploy Duress Alarm. Run it in AWS CloudShell (README.md).
# Safe to run again. Starts nothing that is charged by the hour.
set -euo pipefail
cd "$(dirname "$0")"
region=ap-southeast-2
account=$(aws sts get-caller-identity --query Account --output text)
echo "AWS account $account, Sydney."
read -r -p "Set it up here? Type yes: " answer
[ "$answer" = yes ] || { echo "Nothing was changed."; exit 1; }

# An account holds only one of these. PlateWatch may have made it.
provider="arn:aws:iam::$account:oidc-provider/token.actions.githubusercontent.com"
if ! aws iam list-open-id-connect-providers --output text | grep -qF "$provider"; then
  aws iam create-open-id-connect-provider --url https://token.actions.githubusercontent.com --client-id-list sts.amazonaws.com > /dev/null
fi

aws cloudformation deploy --region $region --stack-name DuressSetup --template-file setup.yaml \
  --capabilities CAPABILITY_NAMED_IAM --no-fail-on-empty-changeset

# CDK's own roles and storage, kept apart from PlateWatch's. Run elsewhere, so it does not look for the app here.
(cd "$(mktemp -d)" && npx --yes aws-cdk@2.1153.0 bootstrap "aws://$account/$region" --qualifier duress --toolkit-stack-name CDKToolkit-duress \
  --cloudformation-execution-policies "arn:aws:iam::aws:policy/AdministratorAccess,arn:aws:iam::$account:policy/DuressDeployLimits")

echo
echo "Done. Copy these into GitHub (README.md, step 2):"
echo "AWS_DEPLOY_ROLE = $(aws cloudformation describe-stacks --region $region --stack-name DuressSetup --query 'Stacks[0].Outputs[0].OutputValue' --output text)"
echo "HOSTED_ZONE_ID = the code beside your domain:"
aws route53 list-hosted-zones --query 'HostedZones[?Config.PrivateZone==`false`].[Name,Id]' --output text | sed 's#/hostedzone/##'
