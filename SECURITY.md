# Security Policy

## Supported Versions

Only the latest official release of Intelligent Search (`com.pixel.intelligentsearch`) receives security fixes. Please update to the latest release before reporting an issue.

| Version | Supported |
| --- | --- |
| Latest release (Android 12 / API 31 and newer) | Yes |
| Earlier releases | No |
| Unofficial builds or forks | No |

## Reporting a Vulnerability

NG Designs takes application security and user privacy seriously. If you discover a security vulnerability or privacy bug in Intelligent Search, please follow these reporting guidelines:

1. **Do NOT open a public GitHub Issue** for security vulnerabilities.
2. Submit your report through either of our private channels:
   - **GitHub Private Vulnerability Reporting** (preferred): [Report a security advisory](https://github.com/Peacetothemountain/Intelligent-Search/security/advisories/new)
   - **Email**: [support.ngdesigns@gmail.com](mailto:support.ngdesigns@gmail.com)
3. Please include:
   - Steps to reproduce the issue or a minimal proof of concept.
   - Affected app version, device model, and Android OS version.
   - Any relevant logs, stack traces, or security-impact details.

### Response Commitment

- **Acknowledgement**: We acknowledge receipt of vulnerability reports within 48 hours.
- **Remediation**: Verified security issues are prioritized for patching and shipped via an expedited release update, with coordinated disclosure once a fix is available.

## Scope

### In Scope
- The official `com.pixel.intelligentsearch` Android application and its release artifacts.
- Tor egress isolation and web/intent launch restrictions (`NetworkPolicy`, `SafeWebLaunch`).
- Encrypted backup cryptography, header authentication, restore sanitization, passkey PRF handling, and Android Keystore / StrongBox key management.
- Local access controls, biometric gates (`BiometricSearchGate`), hidden-app protection, notification/clipboard privacy boundaries, and AppFunctions exposure.
- Intent, deep-link, custom search URL, and custom shortcut validation.

### Out of Scope
- Vulnerabilities in third-party search engines, browsers, password managers, AI API providers, or external services.
- Attacks that require a rooted device, unlocked bootloader, physical access with an unlocked screen lock, or a compromised Android OS.
- Social engineering, phishing, or denial-of-service against external endpoints.

## Security Architecture & Threat Model Summary

Intelligent Search is built around an **On-Device First** threat model with zero developer-operated backend servers and zero analytics or advertising SDKs:

- **Local-Only Personal Data**: Apps, contacts, calendar events, active notifications, and SAF-selected files are indexed strictly on-device. Sensitive data is excluded from Android cloud backup and device-to-device transfer (`allowBackup=false`).
- **Tor Privacy Mode**: When Tor is selected as the search engine, the app fails closed on direct network egress: live web suggestions, definitions, weather, ECB currency rates, AI Answers, Discover website card fetches, and Geocoder Leave-by lookups are blocked; voice search uses on-device speech recognition only; web hand-offs open exclusively in Tor Browser; and restoring a backup never moves the device off Tor.
- **Android Keystore, Attestation & Authentication Binding**: Local secrets (AI API keys, saved backup passphrases, device-local backup keys) are protected by non-exportable AES-256-GCM keys in StrongBox when available, falling back to TEE. Saved backup passphrases use hardware user-authentication-bound keys (and automatically re-wrap onto a bound key once a screen lock is enabled), while hidden apps, the Encrypted Backup page, and interactive passkey restores enforce `BiometricSearchGate` / Credential Manager user verification. Hardware attestation diagnostics verify X.509 certificate chains (including issuer/subject continuity and trusted hardware roots), bind the leaf certificate's public key to the generated key pair, and validate ASN.1 `KeyDescription` challenge and hardware security levels.
- **Encrypted Backups & Restore Hardening**: Portable backups use AES-256-GCM with PBKDF2-HMAC-SHA256 (600,000 iterations) and/or WebAuthn PRF passkey key-slots (`BackupPasskey`). Restore validates payload integrity, schema bounds, and URL/shortcut safety, and never silently enables privacy-sensitive or permission-gated opt-ins (such as Web search, contact sharing, Direct Call, clipboard suggestions, web suggestions, AI Answers, Leave-by time, Notification Shortcut, Floating Search Button, Live Currency Rates, or unconsented Discover website cards).
