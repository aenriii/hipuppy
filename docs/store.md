# Store prep

Notes for getting hi puppy! onto Google Play and the App Store. Signing and upload mechanics are in [dev/ios-release.md](dev/ios-release.md); this file covers listings, questionnaires and review.

## Both stores

- **Positioning.** Describe it as an accountability and habit app for couples and friends (tasks, points, rewards), with privacy front and center. Keep kink vocabulary out of the title, short description and screenshots. Words like "dom/sub" can appear lightly in the long description. Reviewers reject explicit framing; they rarely reject "consensual accountability".
- **Screenshots.** Use the demo seeder (`web/src/lib/__tests__/demo.seed.test.ts`) plus the screenshot harnesses: `ScreenshotTest` for Android, the Chrome script for web. Keep them SFW: water, showers, goodnight texts, head pats.
- **Privacy policy URL** is required by both stores: https://hipuppy.app/privacy (not hosted yet, see legal/TODO.md).
- **Support URL / email:** required by Apple, recommended by Google.
- **Demo account for reviewers:** a seeded dom/sub pair with TOTP. Reviewers can't type a TOTP code, so for review use a **password + recovery code** account, or give the TOTP secret in the review notes. Simplest: a dedicated reviewer account and the recovery code in the notes. Delete it after approval.
- **18+.** The in-app age gate stays. Answer the rating questionnaires honestly; expect 17+ (Apple) / Mature (Play).
- **Reporting and blocking** must be easy to find; reviewers check for this in any app with user-to-user content. Mention where they are in the review notes: the context screen → "us" tab → report; settings → blocked.

## Google Play

1. **Account type.** A new *personal* account must run a closed test with **at least 12 testers opted in for 14 days in a row** before it can apply for production. An organization account (needs a D-U-N-S number) skips this. Start the closed test as early as possible; the 14 days is the long pole.
2. **App signing.** Use Play App Signing. Make an upload keystore (keep it out of the repo; back it up), then put both SHA-256 fingerprints (upload key and Google's app signing key, shown in Play Console → Setup → App signing) into `services.hipuppy.web.androidCertFingerprints`, and the APK key hash into `extraOrigins` (see deploy.md), or Android passkeys won't work.
3. **Data safety form.** Data collected:
   - Personal info → user IDs (username, account ID): collected, required, for app functionality and account management.
   - Messages / other user-generated content (tasks, notes, photos): collected, **encrypted in transit and end-to-end encrypted**. Google's form counts data as "collected" if it leaves the device, even when encrypted, so declare it but say it's encrypted.
   - Photos: as above.
   - App activity: no analytics. Crash logs: none.
   - Not shared with third parties; no data used for ads; users can request deletion (in-app, immediate).
4. **Content rating (IARC).** Answer the sexual content questions truthfully: user-generated, no explicit content provided by the app. Likely result: Mature 17+ / PEGI 16–18.
5. **Target audience:** 18+ only. Don't tick any under-18 age groups (that triggers the Families policy).
6. **Sensitive permissions:** camera (proof photos), notifications. No location, contacts or accessibility service.
7. **UGC policy:** in-app reporting and blocking, terms that ban objectionable content, and moderation. All present.
8. **Distribution alongside Play:** a signed APK on GitHub releases for people who avoid Google (UnifiedPush works there).

## App Store

1. **Enrollment:** individual accounts show your legal name as the seller; organizations show the org name.
2. **App Privacy ("nutrition label").** Data linked to the user: User ID; User Content (photos, other user content), marked as used for App Functionality. Answer "no" to tracking. Apple asks about data you collect, and encrypted content you store still counts, so declare it and mention end-to-end encryption in the description.
3. **Export compliance.** The app uses encryption beyond Apple's standard OS APIs (it ships its own crypto in the Rust core). It qualifies for the mass-market exemption (EAR 5A992 / 740.17(b)(1)); answer the questionnaire accordingly. Set `ITSAppUsesNonExemptEncryption` in Info.plist once you've answered it, so each build doesn't ask. Some years also need an annual self-classification report to BIS; check before launch.
4. **Sign in with Apple.** Because the app offers Google and Discord sign-in, guideline 4.8 requires Sign in with Apple as an equivalent option. The iOS app has it; keep it.
5. **Account deletion** must be possible in-app (guideline 5.1.1(v)). It is: settings → delete.
6. **Guidelines to expect questions on:**
   - 1.1.4 (sexual content): keep listing and screenshots non-explicit.
   - 1.2 (UGC): reporting, blocking, terms, moderation.
   - 5.1.1 (data): privacy policy, deletion.
7. **Age rating:** answer "Mature/Suggestive Themes: Frequent/Intense"; this likely lands on 17+ or 18+ under the newer ratings.
8. **TestFlight:** internal testers don't need review. External testing needs a lighter Beta App Review, which is a good dry run for the real one.
9. **Later (screen-time contracts, v1):** request the Family Controls distribution entitlement early; approval takes weeks.

## Review notes template

> hi puppy! is a consensual accountability app for adults: one person sets tasks and rewards, the other earns points by doing them, or you use it alone for your own habits. All user content is end-to-end encrypted.
>
> Demo account: username `[reviewer]`, recovery code `[code]`. On the sign-in screen choose "recovery code". It's connected to a second demo account with sample tasks and treats.
>
> Safety: report a person from the context's "us" tab; block from requests or settings. Either person can pause or leave a context at any time. 18+ only (age gate at sign-up).
