# pshell-ai for the Pi (arm64): Claude Code for the apps (ai_worker.py, docs/core.md "AI worker").
# Build context: ~/pshell-core/worker (deploy.sh ai puts it there). The code is bind-mounted
# read-only at /app, so a deploy of code needs no rebuild.
FROM node:22-bookworm-slim

ENV PIP_NO_CACHE_DIR=1 PIP_DISABLE_PIP_VERSION_CHECK=1

# ffmpeg and yt-dlp: Kitchen's pages and videos (kitchenai.py); no whisper on the Pi
RUN apt-get update \
 && apt-get install -y --no-install-recommends python3 python3-pip ffmpeg ca-certificates \
 && rm -rf /var/lib/apt/lists/* \
 && pip3 install --break-system-packages "yt-dlp[default]" \
 && npm install -g @anthropic-ai/claude-code \
 && npm cache clean --force

# Claude Code: its config and the sign-in on /state, no self-update (a rebuild updates it)
ENV PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1 DISABLE_AUTOUPDATER=1 \
    HOME=/state/home CLAUDE_CONFIG_DIR=/state/claude XDG_STATE_HOME=/state/xdg XDG_RUNTIME_DIR=/tmp \
    AI_STATE=/state AI_KEY_FILE=/keys/ai.key CORE_URL=http://127.0.0.1:8097 AI_PORT=8098

WORKDIR /app
CMD ["python3", "/app/ai_worker.py"]
