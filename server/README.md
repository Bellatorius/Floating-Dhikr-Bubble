# Poke server

Accounts (phone number and password), people lists and pokes for Floating Dhikr Bubble.
It runs on **Cloudflare Workers** with a **D1** database. Pushes go through **Firebase
Cloud Messaging**, so a poke reaches a phone within seconds even when the app is closed.
All three services are free at this app's size: Workers allows 100,000 requests a day, D1
5 GB, and FCM has no charge. No card is needed.

Without Firebase, accounts and pokes still work, but a poke only shows up when the other
person opens the app.

## Live deployment

Deployed at **https://dhikr-poke.dhikr-poke.workers.dev** (D1 database `dhikr-poke`,
Firebase project `dhikr-bubble`, in the owner's second Google account). Redeploy with
`npx wrangler deploy` after `npx wrangler login`.

## One-time setup

You need a free Cloudflare account and a free Firebase (Google) account. Only you can create
those. After you have signed in, an agent can run the remaining steps from this folder.

### 1. Cloudflare: database and server

```powershell
cd server
npm install
npx wrangler login                      # opens the browser; sign in to Cloudflare
npx wrangler d1 create dhikr-poke       # copy the database_id it prints into wrangler.toml
npx wrangler d1 execute dhikr-poke --remote --file=schema.sql
npx wrangler deploy                     # prints the address, e.g. https://dhikr-poke.<you>.workers.dev
```

Give the app that address by setting a repository variable, then push or re-run the build:

```powershell
gh variable set POKE_SERVER --body "https://dhikr-poke.<you>.workers.dev"
```

### 2. Firebase: instant pushes (free "Spark" plan)

1. Go to https://console.firebase.google.com, choose **Create a project**, and keep the free
   Spark plan. Google Analytics is not needed.
2. Go to **Project settings › General › Your apps** and add an **Android** app with package
   name `com.dhikr.bubble`. You can skip the google-services.json download, because the app
   gets these values from the server.
3. Put these values into `wrangler.toml` under `[vars]`:
   - `FIREBASE_PROJECT_ID`: the Project ID
   - `FIREBASE_SENDER_ID`: the Project number
   - `FIREBASE_APP_ID`: the Android App ID (`1:…:android:…`)
   - `FIREBASE_API_KEY`: the API key (in google-services.json, `current_key`). Set this one
     as a secret so it stays out of the public repo:
     `npx wrangler secret put FIREBASE_API_KEY`
4. Go to **Project settings › Service accounts** and choose **Generate new private key**.
   Then hand the file to the server as a secret and delete the file:

   ```powershell
   Get-Content .\key.json -Raw | npx wrangler secret put FCM_SERVICE_ACCOUNT
   Remove-Item .\key.json
   ```

   The key is a password for sending pushes. Never commit it; `.gitignore` blocks
   `*.service-account.json` as a precaution.
5. Run `npx wrangler deploy` again.

## Testing on the PC

```powershell
cd server
npx wrangler d1 execute dhikr-poke --local --file=schema.sql
npm run dev        # http://localhost:8787 ; the emulator reaches it as http://10.0.2.2:8787
```

Build the app against it:

```powershell
$env:POKE_SERVER = 'http://10.0.2.2:8787'; gradle assembleRelease
```

## API

All requests and responses are JSON. Send `Authorization: Bearer <token>` after signing in.

| Method | Path | Body | Notes |
|---|---|---|---|
| GET | `/config` | | Public Firebase values, or `{push:false}` |
| POST | `/signup` | `phone, password, name` | Returns `{token, user}` |
| POST | `/login` | `phone, password` | 10 wrong tries per number per hour |
| POST | `/logout` | | |
| GET / POST / DELETE | `/me` | `name?`, `fcm?` | DELETE removes the account and its data |
| GET | `/contacts` | | People you added; `blocked` marks the ones you block |
| POST | `/contacts` | `phone` | 404 `not_on_app` if nobody has that number; 60 look-ups a day |
| DELETE | `/contacts/:id` | | |
| POST | `/contacts/:id/block` | `blocked` | Their pokes are dropped silently |
| POST | `/pokes` | `to, text, count` | 100 a day; one every 10 s per person |
| GET | `/pokes/inbox` | | Pokes not yet shown on this phone (last 2 days) |
| POST | `/pokes/:id/ack` | | The phone showed it |
| POST | `/pokes/:id/done` | | Finished; the sender gets a "done" push |

Passwords are stored as PBKDF2-SHA256 hashes (100,000 rounds, random salt). Sign-in tokens
are stored only as SHA-256 hashes. Phone numbers are **not verified** by SMS, so anyone can
sign up with a number that isn't theirs. Blocking is the remedy for unwanted pokes.
