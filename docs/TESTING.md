# Testing status

The automated build and static checks pass in this environment. Physical-device
MediaProjection, overlay, foreground-service, capture, and permission scenarios
require an Android 14+ device or emulator with MediaProjection support.

| Element | Required behavior | Automated result | Device result |
| --- | --- | --- | --- |
| Запустить терминал | Overlay permission check, service and overlay | APK/manifest checked | Требуется устройство |
| Настройки | Opens settings screen | UI compiled | Требуется устройство |
| Pair/market/expiry/duration | Persist with DataStore | Compiled | Требуется устройство |
| Overlay area | Opens selection overlay | Compiled | Требуется устройство |
| Confirm/cancel | Stores or preserves area | Compiled | Требуется устройство |
| Scan | Checks state and creates real capture | Compiled | Требуется устройство |
| Stop | Stops timer/capture and service | Compiled | Требуется устройство |
| Minimize/restore overlay | Hides to icon and restores state | Compiled | Требуется устройство |
| Minimize app | Move task to back; service remains | Compiled | Требуется устройство |
| History | Persists and opens details | Compiled | Требуется устройство |
| Statistics | Displays real local values | Compiled | Требуется устройство |
| Reset statistics | Confirmation; history remains | Compiled | Требуется устройство |
| Notification stop | Stops foreground service | Manifest/notification code checked | Требуется устройство |
| Permission denial | Shows explanation and remains usable | Code path compiled | Требуется устройство |

## Automated checks

- `./gradlew assembleDebug`: passed.
- `./gradlew lintDebug`: passed.
- `:analysis:testDebugUnitTest`: passed.
- APK manifest: API 34 minimum, API 35 target, required permissions present.
- Service manifest: `mediaProjection` foreground-service type present.

No physical Android device or emulator was available in this environment, so real
screen capture, overlay placement, permission flows, and service persistence are
not marked as device-tested.
