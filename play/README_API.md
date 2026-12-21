# Uploading to the Play Store via the Play Developer API (service account)

Goal: the agent can upload the AAB and update listing text directly from the
build machine, without repeated manual logins. Creating the service account
can only be done by the Google account owner (clicks in the browser). After
that, the agent runs:

```
python3 scripts/play_upload.py \
  --keyfile ~/.notula-play/play-api.json \
  --aab ~/Notula-1.60-play.aab \
  --track internal
```

The script creates an edit, uploads the bundle, updates the `internal`
track, updates listings from `play/metadata/<language>/`, then commits.

## Your steps (one time, ±10 minutes)

Prerequisite: an active Play Console account ($25 one-time developer fee +
identity verification completed). Open Play Console once and accept the
developer agreement if prompted — the API cannot skip this step.

### 1. Create the service account in Google Cloud

1. Open https://console.cloud.google.com → create a new project
   (any name, e.g. `notula-play`). Billing is **not** required.
2. **APIs & Services → Library** → search for
   **Google Play Android Developer API** → **Enable**.
3. **IAM & Admin → Service Accounts → Create service account**:
   - Name: `notula-play-api`
   - Project role: no project role needs to be granted.
4. On the created service account → **Keys** tab → **Add key →
   Create new key → JSON** → download the file.
5. Note the service account email address, shaped like:
   `notula-play-api@<project-id>.iam.gserviceaccount.com`

### 2. Grant access in Play Console

1. Open https://play.google.com/console → **Settings → Users and
   permissions** → **Invite users**.
2. Enter the service account email from step 1.5.
3. Under **App permissions**, pick the Notula app (or all apps if the app
   does not exist yet — re-invite/update later after the app is created).
4. Check the permissions:
   - **Manage store listing** (for listing text)
   - **Release to testing tracks** (internal/closed testing)
   - **Release to production** (check only if you want production via API)
5. Send the invite. Wait ±1–5 minutes for access to activate.
6. If prompted to link a Google Cloud project in Play Console
   (Settings → API access), pick the same project as in step 1.

### 3. Store the key file locally

- Save the JSON file locally outside the repo, e.g.
  `~/.notula-play/play-api.json`, with `600` permissions, and never commit
  it to Git. **Do not send the JSON key through chat or paste its contents
  into messages**; keep it on your machine and run uploads locally (or via
  a secure local secret channel). If a key was ever sent through chat,
  revoke/delete it in Google Cloud IAM and create a new key.
- Pass the path via `--keyfile ~/.notula-play/play-api.json`.

## What stays manual in Play Console

The upload script handles the bundle + listing text; Data Safety
(`scripts/play_datasafety.py`) and listing graphics (`scripts/play_upload_images.py`)
are also scriptable via the API. The following forms are still filled in
the browser (answer content is prepared in `play/CONSOLE_CHECKLIST.md` and
`PLAY_STORE.md`):

- Content rating (IARC questionnaire) and target audience
- Foreground service declaration + demo videos
- Pricing/countries (defaults follow the first listing)
