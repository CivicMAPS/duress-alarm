# The app

Checks: in `android/`, with `ANDROID_HOME` set, run `./gradlew testDrillDebugUnitTest lintDrillDebug assembleDrillRelease`, `./check-apk.sh <apk> <id>` and `./end-to-end.sh`.

## Download the test copy

Open the newest "Android" run on GitHub and pick one under Artifacts: `duress-test` is a zip file with the app inside, `duress-test.apk` is the app itself.

If the phone only says "App not installed", an older copy with another signature is still there. Uninstall it everywhere, also in Secure Folder. Samsung's Auto Blocker (Settings, Security and privacy) can stop the install too; turn it back on afterwards.

## The test key, once

Without it every build is signed with a different key, so a new build cannot replace the old one on the phone. The owner does this; the key never goes into the repository or a chat.

1. In AWS CloudShell run `bash test-key.sh`. It makes the key in your home folder and shows its SHA-256 fingerprint, which is not secret.
2. Run `bash test-key.sh secret` and copy the one long line. Do not photograph it.
3. On GitHub: Settings, Secrets and variables, Actions, New repository secret. Name `TEST_SIGNING_KEY`, value the long line.
4. Download `duress-test-key.p12` from CloudShell (Actions, Download file) and keep it with your other keys. CloudShell deletes files it has not seen used for months.

This key is only for the test copy. The live app gets its own.

## Register the test copy with Google

From 2027 Google asks for this worldwide for apps installed outside its store. In Play Console or the Android Developer Console, under Android developer verification, choose Register package name:

1. Package name `com.civicmaps.duress.test`, and the fingerprint from step 1 above.
2. If Google asks for proof, it shows a short snippet. Save it as the GitHub secret `GOOGLE_REGISTRATION`, run the Android workflow again, and upload the new `duress-test.apk` to Google. Then the secret can be deleted.
