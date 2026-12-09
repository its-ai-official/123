# Zynlo

Private AI chat on your phone — offline (llama.cpp on-device) or online (OpenAI-compatible APIs).

**Brand:** `Zynlo` — short, rare, unused name. Flat geometric broken-Z mark with a vermilion signal dot. No gradients, no AI-generated look — built to look like a real company app.

## Build the APK (via GitHub Actions — no install needed)

1. Push this repo.
2. Go to **Actions → Build APK → Run workflow**.
3. When the run finishes, download the `AIPlayground-apk` artifact → `app-release.apk`.
4. Install on your phone (allow "install unknown apps").

## Build locally (Android Studio)

1. `git clone --depth 1 --branch b5700 https://github.com/ggml-org/llama.cpp app/src/main/cpp/llama.cpp`
2. Open the folder in Android Studio (Ladybug+), install NDK 26.1.10909125 + CMake 3.22.1.
3. **Build → Build APK(s) → release**.

## Brand assets

`brand/` — logo SVG/PNG (1024, 512, 192, 96, 48), light variant, and preview sheet.

## Features

- Pick offline (on-device GGUF via llama.cpp) or online chatbot before chatting
- Offline vision + online vision (photo understanding)
- Resumable model downloads, Hugging Face search + custom URL
- System prompt, per-chat image attach

Needs a 64-bit ARM phone. 1B models ≈4 GB RAM; 3B ≈6 GB+.
