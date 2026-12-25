# GoogleUnlimited CLI (`google-unlimited-cli`)

Zero-GUI, standalone Rust backup tool built for **Google Cloud Shell, headless Linux servers, Windows terminals, and macOS terminals**.  
Uploads only in **Original Quality** (`--saver` and `--use-quota` are permanently blocked).

## Prebuilt Downloads (GitHub Actions)
Download the matching self-contained `.zip` bundle (includes both `google-unlimited-cli` and `gotohp-cli` together):
- **Linux x86_64 (static musl — works on Google Cloud Shell)**: `GoogleUnlimited-CLI-Linux-x86_64.zip` / `.tar.gz`
- **Linux arm64**: `GoogleUnlimited-CLI-Linux-aarch64.zip`
- **Windows x64**: `GoogleUnlimited-CLI-Windows-x64.zip`
- **macOS Universal (arm64 + x86_64)**: `GoogleUnlimited-CLI-macOS-universal.zip`

## Quick Start

```bash
chmod +x google-unlimited-cli gotohp-cli_amd64

# First run (saves token to ./gotohp.config with chmod 600)
./google-unlimited-cli --token "YOUR_OAUTH_TOKEN" --folder "/path/to/your/photos"

# Later runs (reuses saved ./gotohp.config)
./google-unlimited-cli --folder "/path/to/your/photos"

# Interactive mode (prompts for token, folder, and optional album)
./google-unlimited-cli
```

See [DOCS.md](../DOCS.md) for full installation instructions, Google Cloud Shell setup, flags, skip/unskip, watch mode, and troubleshooting.

## Build from Source

```bash
cd google-unlimited-cli
cargo test
cargo build --release
```
