# Control X Backend API & Multi-Provider AI Proxy

This backend powers **AI Chat** (`/api/v1/chat`), dynamic voice intent routing (`/api/v1/assistant/interpret`), screen automation planning (`/api/v1/agent/plan`), and optional MySQL storage while keeping all **Google Gemini**, **NVIDIA NIM**, and **OpenAI-compatible** API keys strictly on the server and out of the Android APK.

## Supported AI Providers (Server-Side Hidden Keys)

Set at least one provider API key in your environment (never commit real keys):

- **Google Gemini:** `GEMINI_API_KEY=...` (`GEMINI_MODEL` defaults to `gemini-2.5-flash`)
- **NVIDIA NIM:** `NVIDIA_API_KEY=...` (`NVIDIA_MODEL` defaults to `nvidia/nemotron-3-ultra-550b-a55b`)
- **OpenAI / Compatible:** `AI_API_KEY=...`, `AI_BASE_URL=https://api.openai.com/v1/chat/completions`, `AI_MODEL=gpt-4o-mini`
- Optional `AI_PROVIDER=auto|gemini|nvidia|openai` (defaults to `auto`).

## Zero-MySQL Standalone Mode vs Full Docker Compose

- **Standalone mode (1 step — great for Render/Railway free tier or quick PC testing):**
  Leave `MYSQL_PASSWORD` empty! The server automatically starts with `InMemoryDeviceAuthRepository` (`storage=standalone`), issuing per-device bearer tokens and enforcing rate limits with no database setup required:

  ```powershell
  $env:GEMINI_API_KEY="your-key"
  gradle -p server run
  ```

- **Full Docker Compose mode (with MySQL 8.4 persistence):**
  1. Copy `.env.example` to `.env` and set `MYSQL_PASSWORD` plus `GEMINI_API_KEY` / `NVIDIA_API_KEY`.
  2. Start API + MySQL:

     ```powershell
     docker compose up -d --build api mysql
     ```

- **One-click Cloud Deploy (Render):**
  `render.yaml` in the repo root deploys `./server/Dockerfile` directly as a Docker Web Service; set `GEMINI_API_KEY` or `NVIDIA_API_KEY` in the Render dashboard, then enter your `https://<app>.onrender.com` URL in Control X **Setup & AI**.

## Endpoints

- `GET /health` — status, active `provider`, `model`, `storage` mode, and `chatEnabled`
- `POST /api/v1/devices/register` — issues a unique per-device bearer token
- `POST /api/v1/chat` — per-device bearer auth required; multi-turn conversational chatbot (`history` + `message`)
- `POST /api/v1/assistant/interpret` — per-device bearer auth required; maps natural voice commands + conversation history to typed Android actions
- `POST /api/v1/agent/plan` — per-device bearer auth required; proxies ReAct screen-control planning
- `POST /api/v1/commands` — per-device bearer auth required; logs command history
- `POST /api/v1/app-inventory` — per-device bearer auth required; stores latest app catalog snapshot
