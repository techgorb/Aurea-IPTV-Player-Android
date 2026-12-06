# AUREA 0.10.80 R4.9.1 — release-gate audit

## Scope

R4.9.1 is a source-only correction to the Windows stage-[7/12] preflight and its regression coverage. Application code, dependencies, Android manifest service registration, and release identity are unchanged from R4.9.

## Contract audit

| Release gate | Actual implementation | Updated preflight |
|---|---|---|
| Background media controls | `MediaLibraryService` + `MediaLibrarySession` | Requires service class and session builder |
| Notification | `Notification.MediaStyle` bound to `session.platformToken`; Play/Pause/Stop actions | Checks style, session token and actions |
| Activity visibility | Activity/runtime sets visibility; service reads it | Requires `isPlayerUiVisible()` in service, not `setPlayerUiVisible()` |
| Cross-season auto-next | `nextAfter`, `nextConsecutiveAfter`, complete-provider/season guards | Requires shipped resolver symbols, rejects retired `isAfter` assumption |
| Batch integration | Existing 12-stage Windows batch | Stage [7/12] still runs `check-phone-regressions.ps1` |
| CI integration | Python source-regression workflow | New alignment regression is part of CI |

## Safety properties retained

- No preflight stage skipped.
- No Lint suppression, Lint baseline, `abortOnError=false`, or relaxed error policy.
- Media3 and LibVLC versions remain pinned.
- Source/category background-playback checks and Android Auto enabled-category filters remain active.
- The auto-next resolver still requires verified sequence data and the shared one-shot guard.
- Existing compiler, Media3 opt-in, ByteOrderMark, download resume, subtitle attachment, provider and security regressions remain in the project.

## Execution boundary

The source and regression checks are complete as described in `VALIDATION-0.10.80-R4.9.1.md`. Native Windows PowerShell and Android Gradle/device execution were unavailable here; no successful Windows batch or APK build is claimed.
