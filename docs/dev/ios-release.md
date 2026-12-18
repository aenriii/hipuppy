# iOS release (TestFlight)

Builds are signed in CI by `.github/workflows/ios-release.yml`, using an App Store Connect API key and Xcode's cloud-managed signing. No certificates or profiles live in the repo or on anyone's laptop.

## One-time setup (after Apple Developer enrollment is active)

1. **Team ID.** developer.apple.com → Account → Membership details. It's 10 characters.
2. **App ID.** Certificates, Identifiers & Profiles → Identifiers → +, App IDs, bundle ID `app.hipuppy.ios` (explicit). Turn on:
   - Associated Domains (passkeys on hipuppy.app)
   - Push Notifications
   - Sign in with Apple
   Automatic signing can also create this on the first CI run, but doing it by hand lets you check the capabilities.
3. **APNs key** (for the server). Keys → +, enable Apple Push Notifications service, download `AuthKey_<id>.p8` once. Give the server the key ID, Team ID and file as `services.hipuppy.push.apns` (example in docs/deploy.md), with topic `app.hipuppy.ios`. The same key works for every app on the team.
4. **App record.** App Store Connect → Apps → +, iOS, bundle ID `app.hipuppy.ios`, SKU anything (for example `hipuppy`). The name must be unique on the store.
5. **API key for CI.** App Store Connect → Users and Access → Integrations → App Store Connect API → Team Keys → +, role **Admin**. Cloud signing needs Admin to create the distribution certificate; App Manager can't. Download the `.p8` once.
6. **GitHub secrets** (repo → Settings → Secrets and variables → Actions):

   | Secret | Value |
   |---|---|
   | `APPLE_TEAM_ID` | the Team ID |
   | `ASC_KEY_ID` | API key ID |
   | `ASC_ISSUER_ID` | issuer ID shown above the keys list |
   | `ASC_KEY_P8` | full contents of the API key `.p8`, including the BEGIN/END lines |

7. **Passkeys on the domain.** Set `services.hipuppy.web.appleAppIds = [ "<TEAM ID>.app.hipuppy.ios" ];` on the server. Check `https://hipuppy.app/.well-known/apple-app-site-association` returns JSON. Apple's CDN caches it, so changes can take a while to reach devices.

## Shipping a build

Actions → ios-release → Run workflow, or push a tag `ios-v1.0.0`. The build number is the workflow run number, and the version is `MARKETING_VERSION` in `ios/project.yml`. After processing (about 10–30 minutes), the build shows up in TestFlight. Internal testers (people on your team) can install it right away; external testers need a short Beta App Review first.

## Local builds

`cd ios && xcodegen generate`, open `HiPuppy.xcodeproj` and pick your team under Signing & Capabilities. Don't commit the team; CI passes it in.

## Notes

- Pushes carry no content: `{"aps":{"alert":{"loc-key":"push.generic"}}}`. iOS looks up `push.generic` in the app's string catalog, so no Notification Service Extension is needed.
- The entitlements file says `aps-environment: development`; exporting for App Store Connect switches it to production.
- App Review will look closely at an app like this. Keep the store listing about accountability and habits, keep the 18+ gate, and point to the report and block features in the review notes. Give reviewers a demo account with a filled-in context (the web demo seeder, `web/src/lib/__tests__/demo.seed.test.ts`, makes one).
