# SO AI Toolkit

Android application with two workspaces:
- **AI-so-reader** — inspect ELF shared libraries, view ELF metadata, and create verified byte-level patches.
- **AI-agent** — chat with a configurable OpenAI-compatible or Anthropic API and use local file/ELF tools.

## API configuration
Each workspace has an independent profile: base URL, API key, model, protocol, and optional custom headers. Secrets are stored with AndroidX Security Crypto encrypted preferences. Requests are sent directly from the device to the configured endpoint.

## File access
The app uses Android's Storage Access Framework for user-selected files and folders. It does not silently obtain access to every file. The user explicitly grants access. Destructive actions require confirmation. Android scoped-storage restrictions still apply.

## ELF patching
The first version supports inspection and explicit byte patches by file offset. It validates the offset and expected original bytes, creates a backup, writes to a temporary file, verifies the result, and then replaces the selected output. It does not bypass DRM, licensing, anti-cheat, or app security controls.

## Build
GitHub Actions runs `gradle assembleDebug` on pushes to `main` and manual dispatches. Download the APK from the workflow's Artifacts section.

The generated APK is a debug build, not a Play Store release. Release signing must be configured separately using repository secrets.
