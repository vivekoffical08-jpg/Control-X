# Control X Backend API & Chatbot Proxy

This backend stores device sessions safely and proxies all **NVIDIA NIM (Nemotron)**, **Google Gemini**, **OpenAI**, or **Groq** chatbot & action-routing calls so AI API keys stay strictly on the server and are never packaged in the Android APK.

## 1. Standalone Zero-MySQL Quick Start (Easiest for Render / Railway / Windows PC)

If `MYSQL_PASSWORD` is left blank (or `STORAGE_MODE=standalone`), the server boots immediately without MySQL using concurrent storage + optional JSON device persistence (`CONTROLX_DATA_DIR`):

### Cloud deploy in 2 minutes (Render / Railway / Koyeb)
1. Deploy this repository using the included [render.yaml](../render.yaml) or [Dockerfile](Dockerfile).
2. Add **one** environment variable:
   - `NVIDIA_API_KEY` (default `nvidia/nemotron-3-ultra-550b-a55b`), **or**
   - `GEMINI_API_KEY` (default `gemini-2.5-flash`), **or**
   - `OPENAI_API_KEY` (`gpt-4o-mini`) / `GROQ_API_KEY` (`llama-3.3-70b-versatile`).
3. Copy your deployed `https://...` URL and paste it in **Control X → Setup & AI → Optional Cloud AI**.

### Local Windows/Linux PC on Wi-Fi
```powershell
$env:NVIDIA_API_KEY="nvapi-..."   # or $env:GEMINI_API_KEY="AIza..."
gradle -p server run
```
Find your PC's Wi-Fi IP (`ipconfig`, e.g., `192.168.1.10`) and enter `192.168.1.10:8080` in **Control X → Setup & AI**.

## 2. Full Docker Compose + MySQL 8.4 Mode

1. Copy `.env.example` to `.env`, set `MYSQL_PASSWORD` / `MYSQL_ROOT_PASSWORD`, and set `NVIDIA_API_KEY` or `GEMINI_API_KEY`.
2. Start with Docker Compose:
   ```powershell
   docker compose up -d --build api mysql
   ```

The server listens on `CONTROLX_SERVER_PORT` / `PORT` (default `8080`) and reports `"aiConfigured"`, `"provider"`, `"model"`, and `"storage"` on `GET /health`.

## Endpoints

- `GET /health` — health, active AI provider/model, and storage mode (`mysql` / `standalone`)
- `POST /api/v1/devices/register` — issues a unique per-device bearer token
- `POST /api/v1/assistant/interpret` — per-device bearer auth; supports multi-turn `conversationHistory` for chatbot Q&A and structured Android intents
- `POST /api/v1/agent/plan` — per-device bearer auth; proxies ReAct screen-control planning
- `POST /api/v1/commands` — per-device bearer auth; logs command history
- `POST /api/v1/app-inventory` — per-device bearer auth; stores latest app catalog snapshot
