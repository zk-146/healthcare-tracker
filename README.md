# healthcare-tracker

## Connect a Fitbit

The app reads workouts, daily steps, heart numbers and sleep from your Fitbit through the Google
Health API. You need your own Google Cloud project for this.

### Set up Google Cloud

In the [Google Cloud Console](https://console.cloud.google.com/):

1. Create a project.
2. Enable the **Google Health API** for that project.
3. Set up the OAuth consent screen. Leave the app in **Testing** status and add the Google account
   that your Fitbit uses as a test user.
4. Add these three scopes to the consent screen:
   - `https://www.googleapis.com/auth/googlehealth.activity_and_fitness.readonly`
   - `https://www.googleapis.com/auth/googlehealth.health_metrics_and_measurements.readonly`
   - `https://www.googleapis.com/auth/googlehealth.sleep.readonly`
5. Create an OAuth client of the web application type, with this authorised redirect URI:
   `http://localhost:8080/api/v1/integrations/google-health/callback`

### Configure the app

Generate a key for encrypting the stored tokens:

```sh
openssl rand -base64 32
```

Create a file named `.env` next to `docker-compose.yml`:

```sh
GOOGLE_HEALTH_ENABLED=true
GOOGLE_HEALTH_CLIENT_ID=<client id of your OAuth client>
GOOGLE_HEALTH_CLIENT_SECRET=<client secret of your OAuth client>
GOOGLE_HEALTH_TOKEN_KEY=<the key you generated>
```

Git ignores `.env`. Never commit the client secret.

Start the app, or restart it if it is already running:

```sh
docker compose up --build
```

This also starts an `ollama` service that needs an NVIDIA GPU and downloads a model of about 9 GB.

Open <http://localhost:8080>, register (first time) or sign in, and press **Connect watch**. Approve
access to all three kinds of data on Google's page. If you leave one out, the page you land on names
it; to add it, press **Disconnect**, then **Connect watch**. After approving, go back to the app and
reload the page. Data appears after the next hourly sync.

### Reconnecting

- **Every week.** While the OAuth app is in Testing status, Google's refresh token expires after
  about 7 days. When the app asks you to reconnect, press **Reconnect**.
- **Older connections.** A Fitbit connected before the app asked for the three scopes above must be
  connected again: press **Disconnect**, then **Connect watch**.
