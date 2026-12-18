# Installation Guide (No PC Required — Samsung Galaxy F15, Android 16)

## 1. Install the ACA Control APK
1. Download or transfer `app-debug.apk` onto your Galaxy F15 (e.g., into `Downloads`).
2. Open **My Files**, tap `app-debug.apk`, and allow **Install unknown apps** if prompted.
3. Launch **ACA Control**.

## 2. Complete Permission Onboarding
1. **Allow Notifications**: Grant `POST_NOTIFICATIONS` so the persistent localhost bridge status and Emergency Stop notification remain visible.
2. **Enable Accessibility Service**: Tap **Open Settings** -> **Installed apps** -> **ACA Automation Engine** -> toggle **On**.
   - *Samsung Android 14–16 Restricted Settings note*: If Android greys out Accessibility for a sideloaded APK, open **Settings -> Apps -> ACA Control -> three-dot menu (top right) -> Allow restricted settings**, authenticate with PIN/biometrics, then return to Accessibility and enable **ACA Automation Engine**.
3. **Enable Notification Bridge** (optional): Grant **Notification access** to **ACA Notification Bridge**.
4. **Screen Capture** (optional): Tap **Authorize** for MediaProjection (or rely on Android 11+ Accessibility `takeScreenshot` fallback).
5. **Authorized Folders** (optional): Tap **Add Folder** to grant Storage Access Framework (SAF) access to a specific folder (e.g., `Documents/ACA`).
6. **Battery Optimization (One UI)**: Set **Settings -> Apps -> ACA Control -> Battery -> Unrestricted** so One UI does not kill the localhost bridge while Termux runs in the background.

## 3. Install the Termux Client
Inside **Termux** on the same phone:

```bash
cd /path/to/repo/termux
bash install.sh
```

Copy your token from **ACA Control -> Settings -> API Token** (or **Dashboard -> Copy Termux Env Exports**), then update `~/.config/aca/config.json`:

```bash
nano ~/.config/aca/config.json
```

Verify connectivity:

```bash
aca-cli health
aca-cli status
aca-cli device
```
