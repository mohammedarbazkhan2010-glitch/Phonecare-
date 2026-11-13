# PHONE CARE: Consent-First Device Management (Android)

Monitor your own devices, or devices whose owners explicitly granted access.
Nothing is collected, and no camera or microphone is used, without the owner's
on-device approval.

## Roles
- **Owner device**: the phone being monitored. Owner controls every grant.
- **Controller device**: the phone of an authorized viewer (e.g. you, or a family member).
- **Relay (optional)**: forwards ciphertext only. It never holds keys.

## Principles
1. Consent is created on the owner's device, scoped, and expiring.
2. Owner can view active access, revoke any grant, or disconnect (wipe pairing keys) at any time.
3. Camera/mic: never silent. The owner either approves each session, or turns on standing "Live access" once
   (expires within 30 days, revocable instantly). Either way: foreground service, persistent notification,
   system camera/mic indicator, and an audit entry every time capture starts.
4. No call interception, no hidden mode, no app-icon hiding.
5. Every access is written to a local audit log the owner can read.

## Scopes
| Scope | Background sync | Notes |
|---|---|---|
| BATTERY, CHARGING, HEALTH, NETWORK | Yes (WorkManager) | Default grants, still require pairing approval |
| LOCATION | Yes, if owner granted background location | Persistent "sharing location" notification |
| CAMERA_LIVE, MIC_LIVE | **No** | Owner approves per session, or turns on standing Live access (max 30 days) |

## Android constraints (why the design looks like this)
- Android 11+/14: camera/mic foreground services must start while the app is visible, so remote
  "silent start" is impossible by platform design. The owner approves in-app, which starts the service.
- Background location needs separate runtime permission plus a visible notification.
- WorkManager minimum periodic interval is 15 minutes. Use FCM high-priority messages for on-demand refresh.

## Crypto
- Identity key: EC P-256 in Android Keystore (AGREE_KEY), non-exportable.
- Pairing: QR shows owner public key + one-time token (5 min expiry). Controller replies with its public key.
  Owner confirms a 6-digit safety code shown on both screens (blocks MITM).
- Session key: ECDH, then HKDF-SHA256 (salt = pairingId), then AES-256-GCM, random 96-bit IV, AAD = pairingId|scope|counter.
- Counter in AAD prevents replay. Local grants are encrypted at rest with a Keystore AES key.
- Hardening TODO: ephemeral-key ratchet for forward secrecy, Play Integrity attestation, certificate pinning, biometric gate on grant changes.

## Layout
- `crypto/E2EE.kt`: keys, ECDH, AES-GCM
- `consent/ConsentStore.kt`: scoped grants, media approvals, audit log
- `pairing/PairingManager.kt`: QR payload, safety code
- `sync/DeviceSyncWorker.kt`: background battery/network/location
- `media/MediaSessionService.kt`: consent-gated camera/mic foreground service
- `AndroidManifest.xml`: permissions and services

## Not yet implemented
Compose UI screens (Pairing, Active Access, Permissions, Audit Log), relay server, FCM wiring,
camera/mic stream transport (WebRTC recommended, DTLS-SRTP on top of the pairing keys), tests.
Not compiled or tested yet.
