# Credentials, dependency injection, host tests

Where tokens live, how Koin is organised and how the host tests are laid out.

Keep it current when this area changes.

## Credentials and settings

- Server tokens live in an AES-GCM encrypted DataStore (`CredentialStore`) keyed by the Android Keystore (iOS: `KeychainCredentialStore`, generic-password items of service `com.chapterplayer.credentials`, the same keys, after first unlock, this device only), not in Room (the Room `token` column stays, empty).
- Audiobookshelf signs in with username and password (`AbsSignIn`, port `AbsSignInPort`) and keeps a refresh token (`<serverId>.refresh`); `AbsSessionManager` refreshes the access token before it expires and on a 401 (one refresh at a time per server; a rejected refresh means `SignInRequiredException`, shown as "Sign in again" in Settings).
- Libraries the user turned off are stored in `excluded_libraries`.
- App preferences (theme, library layout, car resume) live in `AppSettings`.
- Tests that write to a DataStore use `InMemoryPreferencesDataStore`, because DataStore cannot rewrite its file on Windows

## Cloudflare Access

- Module `access-gate/` (no ChapterPlayer types, reusable): `Origin`, `AccessToken`, `AccessTokens`, `passAccessGate` (Ktor) and `AccessGateInterceptor` (OkHttp). It adds `CF-Access-Client-Id` and `CF-Access-Client-Secret` over https only, to the token's own origin only, on every redirect hop.
- A Cloudflare answer is told apart before any sign-in handling (`gateAnswer`: redirect to `*.cloudflareaccess.com` = token needed or refused; 401 or 403 with `Cf-Access-Aud` = token needed or refused; other 403 with `cf-mitigated`, or `Server: cloudflare` with HTML = blocked) and thrown as `AccessGateException`, so it never signs a server out.
- The `Cf-Access-Aud` rule comes from a real application with a Service Auth policy (15 Dec 2026, `docs/DEVICE_CHECKS.md`); the others are not checked against one.
- `AccessTokenStore` keeps the tokens by origin in the `CredentialStore` (`access:<origin>`, listed in `access:index`); deleting a server removes those no other server uses.
- Every HTTP path takes the tokens: the API clients (`HttpClientFactory`), covers, downloads, the Media3 data source and the iOS player (`StreamAuthorizer`, fixed headers; how AVPlayer treats a redirect is unverified).

## Dependency injection

- Dependency injection is Koin (Classic DSL).
- `commonMain/.../di/CommonModules.kt` holds the shared bindings and the qualifiers:
  - `commonModules`: DAOs, network, stores, sources, servers and sync, `commonRepositoryModule` (the book repository), `commonBrowseModule`, `commonPlaybackModule` (progress, queue, mirrors, bookmarks, history, stats, `PlaybackStarter`) and every view model;
  - each platform provides the database, the DataStores, the credential store, the Plex client id, connectivity, `AppInfo`, the debug flag, `BlockingIoQualifier`, `DayZone`, `ListeningClock`, and the player and download parts: `PlaybackController`, `LocalBookFiles`, `DownloadController`, `DownloadStorage`, `DownloadOverview`, `NotificationPermission` and `PlatformFeatures`
  - Android's modules in `androidMain/.../di/KoinModules.kt` include them (`sharedModules`, started by the Application);
  - iOS starts `commonModules` + `iosModules` (platform, `iosPlaybackModule`, `iosDownloadModule`) through `initKoin` (`di/KoinStart.kt`, once);
  - its platform module is `platformModule(PlatformParts)` (`di/PlatformModule.kt`), which `KoinModulesTest` builds from fakes so a missing qualified binding fails.
- Koin fails when a screen opens, not at build time, so `KoinModulesTest` runs `verify()` over every module: add a new class to a module and the test shows what it still needs

## In-app update (0.5.21)
- Shared: `UpdateController` (reads the release's `latest.json`, not the API; checks at the front and from `UpdateWorker`, automatic ones at most once in 6 hours, the found update kept in `AppSettings.foundUpdate`;
  `UpdateState`, Later in memory, Skip in `AppSettings.skippedUpdate`, one run at a time) and the `ApkInstaller` interface; `domain/update/UpdateRules.kt` holds the release rules (`updateFrom`, `apkProblem`).
- The release must list exactly one `ChapterPlayer-x.y.z.apk` under this repository's releases, signed with the release key.
- The app downloads only an asset whose API address starts with `RELEASE_ASSET_API`; otherwise the old browser link is used. The request is anonymous.
- Android: `AndroidApkInstaller` (file in `cacheDir/updates`, `.part` then rename when the size matches, `getPackageArchiveInfo` must give our package and a higher versionCode, PackageInstaller session with `USER_ACTION_NOT_REQUIRED`), `InstallResultReceiver` (not exported). iOS binds `NoApkInstaller`; a Play install (`appUpdates = false`) and debug builds do none of it.
- Android always asks to confirm an install, except on 12 and up when this app installed the version being replaced. The confirm screen is started only while the app is in front; otherwise the update waits as Ready and is offered on the next open.
- The manifest has `REQUEST_INSTALL_PACKAGES` and `UPDATE_PACKAGES_WITHOUT_USER_ACTION`. A Play bundle must not carry them (`PLAY_RELEASE.md`).

## Tests

- Host tests in `shared/src/androidHostTest` (`./gradlew :shared:testAndroidHostTest`), which also runs `shared/src/commonTest`:
  - tests of pure shared code (most `domain/*` rules, the iOS stand-ins, `ForegroundSync`) that also run on iOS (`:shared:iosSimulatorArm64Test`, macOS CI only). commonTest uses kotlin.test and coroutines-test only, no fakes from `androidHostTest/testing` and no fixtures, and Kotlin/Native rejects commas in backtick test names.
- Room migrations are tested on real database files: `DatabaseMigrationTest` builds a database at each exported schema version, writes rows, and opens it at the current version through Room's migration path on `sqlite-bundled-jvm` (test only; Android's app database uses the framework SQLite, which cannot run on the host).
- Parsers are tested against recorded server responses in `src/androidHostTest/resources/fixtures`: real structure, synthetic text, ids, paths and tokens.
- The repo is public, so never commit real server data
