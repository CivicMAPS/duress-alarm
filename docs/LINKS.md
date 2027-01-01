# Duress Alarm links

As at 1 January 2027. This file holds no passwords or keys, and none may be added: this repository is public.

## Do next, at your PC, in this order

The order matters: Google ties the map key to the signing key, so the signing key comes first.

| Step | What it gives you | Section |
|---|---|---|
| 1. Make the test signing key | New versions install over the old one | [Signing key](#1-signing-key) |
| 2. Register the app with Google | Installs keep working as Google's 2027 rule arrives | [Google developer account](#2-google-developer-account) |
| 3. Make the map key | The map during an alarm | [Google Cloud account](#3-google-cloud-account) |
| 4. Make the routes key | Arrival times and the road route | [Google Cloud account](#3-google-cloud-account) |

You can do steps 1, 3 and 4 while Google is still checking step 2.

## 1. Signing key

1. Open [AWS CloudShell, Sydney](https://ap-southeast-2.console.aws.amazon.com/cloudshell/home?region=ap-southeast-2) and run:

   ```
   curl -fsSLO https://raw.githubusercontent.com/CivicMAPS/duress-alarm/main/android/test-key.sh && bash test-key.sh
   ```

   It shows two fingerprints. They are not secret. Keep them open: step 2 needs the **SHA-256** one, and step 3 the **SHA-1** one.
2. Run `bash test-key.sh secret` and copy the one long line. **This is the secret one.** Do not photograph it or send it to anyone.
3. Add it as a [GitHub secret](https://github.com/CivicMAPS/duress-alarm/settings/secrets/actions) named `TEST_SIGNING_KEY`.
4. In CloudShell choose Actions, Download file, `duress-test-key.p12`. Keep it with your other keys. CloudShell deletes old files.

The first version signed with this key needs one last uninstall, also in Secure Folder. After that, new versions install over the top.

## 2. Google developer account

| What | Link |
|---|---|
| Play Console (if your verified account is a Google Play one) | https://play.google.com/console |
| Android Developer Console (if it is for apps outside Google Play only) | https://android.google.com/developerconsole |
| Guide for Play Console | https://developer.android.com/developer-verification/guides/google-play-console |
| Guide for Android Developer Console | https://developer.android.com/developer-verification/guides/android-developer-console |
| Google's steps to register a package name | https://support.google.com/android-developer-console/answer/16640821?hl=en |
| Why Google asks for this, and when | https://developer.android.com/developer-verification/guides |

Use the console your verified account is already in. You do not need both.

1. Choose **Register package name** and enter `com.civicmaps.duress.test`.
2. Add the **SHA-256** fingerprint from step 1. The status becomes "In review".
3. If Google asks you to prove you own it, it shows a short snippet. Save that as the GitHub secret `GOOGLE_REGISTRATION`, run the [Android workflow](https://github.com/CivicMAPS/duress-alarm/actions/workflows/android.yml) on `main`, and upload the new `duress-test.apk` to Google. You can delete the secret afterwards.
4. Google emails you, and the status becomes "Registered".

Also look whether PlateWatch is registered in the same place.

The live app, `com.civicmaps.duress`, is registered later with its own key. Do not register it with the test key.

## 3. Google Cloud account

| What | Link |
|---|---|
| Google Cloud console | https://console.cloud.google.com |
| Billing (must be on, even for free use) | https://console.cloud.google.com/billing |
| Keys and credentials | https://console.cloud.google.com/google/maps-apis/credentials |
| Switch on Maps SDK for Android | https://console.cloud.google.com/apis/library/maps-android-backend.googleapis.com |
| Switch on Routes API | https://console.cloud.google.com/apis/library/routes.googleapis.com |
| Daily limits (quotas) | https://console.cloud.google.com/google/maps-apis/quotas |
| Google's guide: map key | https://developers.google.com/maps/documentation/android-sdk/get-api-key |
| Google's guide: routes key | https://developers.google.com/maps/documentation/routes/get-api-key |
| Google's guide: keeping keys safe | https://developers.google.com/maps/api-security-best-practices |
| Google's guide: budget warnings | https://docs.cloud.google.com/billing/docs/how-to/budgets |
| Prices | https://developers.google.com/maps/billing-and-pricing/pricing |

Make **two separate keys**. One is inside the app, where anyone can read it. The other must never leave the server.

| | Map key | Routes key |
|---|---|---|
| Google service | Maps SDK for Android | Routes API |
| API restriction | Maps SDK for Android only | Routes API only |
| Application restriction | Android apps: `com.civicmaps.duress.test` and the **SHA-1** fingerprint | None, because the server's address can change. The daily limit protects it |
| Where you save it | [GitHub secret](https://github.com/CivicMAPS/duress-alarm/settings/secrets/actions) `MAPS_ANDROID_KEY` | [AWS Secrets Manager, Sydney](https://ap-southeast-2.console.aws.amazon.com/secretsmanager/listsecrets?region=ap-southeast-2) |
| Cost | Free | 5,000 requests a month free, then about US$10 per 1,000 |

**Project and billing, once:** make one project for the test copy, switch on billing, and set a budget warning. A budget only warns you. It does not stop spending, so also set the daily limit below.

**Map key:** switch on Maps SDK for Android, make the key, add both restrictions, save it as `MAPS_ANDROID_KEY`, then run the [Android workflow](https://github.com/CivicMAPS/duress-alarm/actions/workflows/android.yml) on `main` and install the new build.

**Routes key:**

1. Switch on Routes API, make the key, and restrict it to Routes API.
2. Under quotas, set a daily limit for computing routes, such as 1,000. Five responders in a 15-minute alarm use about 150, and up to twice that within 1 km.
3. In AWS Secrets Manager open the secret described as "the Google key for routes". Choose Retrieve secret value, Edit, Plaintext, and replace `not-set` with the key. No quotes. **Never delete this secret:** the server cannot start without it.
4. In [AWS ECS, Sydney](https://ap-southeast-2.console.aws.amazon.com/ecs/v2/clusters?region=ap-southeast-2) open the cluster, then the service. Choose Update, tick **Force new deployment**, and choose Update.

Never paste either key into a chat, an email or a file in this repository.

## Test server

| What | Link |
|---|---|
| Administrator page | https://duress.dev.civicmaps.com.au |
| Is it running? Should show `{"ok":true}` | https://duress.dev.civicmaps.com.au/api/health |
| Preview or deploy an update | https://github.com/CivicMAPS/duress-alarm/actions/workflows/deploy.yml |

## GitHub

| What | Link |
|---|---|
| Repository | https://github.com/CivicMAPS/duress-alarm |
| Pull requests | https://github.com/CivicMAPS/duress-alarm/pulls |
| App builds. Open the latest run on `main`, then `duress-test` at the bottom for the `.zip` | https://github.com/CivicMAPS/duress-alarm/actions/workflows/android.yml |
| Secrets | https://github.com/CivicMAPS/duress-alarm/settings/secrets/actions |
| Variables | https://github.com/CivicMAPS/duress-alarm/settings/variables/actions |

## AWS

| What | Link |
|---|---|
| What is deployed (`Duress-test`) | https://ap-southeast-2.console.aws.amazon.com/cloudformation/home?region=ap-southeast-2 |
| Server warnings | https://ap-southeast-2.console.aws.amazon.com/cloudwatch/home?region=ap-southeast-2#alarmsV2: |
| Costs | https://console.aws.amazon.com/costmanagement/home |

## Guides

| What | Link |
|---|---|
| Where the work stands | https://github.com/CivicMAPS/duress-alarm/blob/main/docs/plans/HANDOFF.md |
| Phone test: accounts and setup | https://github.com/CivicMAPS/duress-alarm/blob/main/docs/testing/accounts-and-readiness.md |
| Phone test: alarms | https://github.com/CivicMAPS/duress-alarm/blob/main/docs/testing/alarms.md |
| Phone test: location and map | https://github.com/CivicMAPS/duress-alarm/blob/main/docs/testing/location.md |
| The app's keys and installing it | https://github.com/CivicMAPS/duress-alarm/blob/main/android/README.md |
| AWS setup, deploying and costs | https://github.com/CivicMAPS/duress-alarm/blob/main/deploy/aws/README.md |
| Server commands and lost sign-ins | https://github.com/CivicMAPS/duress-alarm/blob/main/server/README.md |
