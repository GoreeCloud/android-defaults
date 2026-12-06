# PackageGuard candidate verifier audit

Review only. Exact Google Maven com.android.tools.build:apksig:9.5.0 JAR SHA-256 7ae2e5980c77d853e3513074ee7c822bbdcdcde1668889d17faa7fe8bc8aa821 (506609 bytes); POM SHA-256 f48d12bf5fad7f0c2a7897119bee561ff7731711f3b067070c95a0694b09fd6a. Independent official repository byte match and local static/DEX audit. Apache-2.0 license present, zero POM dependencies, 267 Java 8 class files, no bundled native libraries. No Android runtime dependency admitted. Upstream README explicitly targets host usage; API 26 SDK stubs unavailable locally, Android API 35 and 37.1 class-reference inventory lacks LambdaMetafactory (D8 desugaring may handle this, not a runtime verdict). D8 API26 compilation passed. Source revision mapping, detailed source/member/provider and vulnerability review, license notices, bounded Android test-only runtime qualification, and malformed/rotation matrix remain required.

Run only with reviewed installed SDK and exact locally verified candidate jar:
`ANDROID_HOME=<authorized-sdk> python3 apk-installer/ci/test_packageguard_api.py <verified-apksig-9.5.0.jar>`

The probe uses synthetic inert fixtures and Java source-file execution, compares certificate identity to the existing SDK oracle on API 26/28/35, requires rejection of a signed-entry mutation, and verifies original bytes. No user APK/key, network access, device operation, production packaging, trust or update-eligibility claim. Do not add this JAR to the app until dependency admission and Android qualification pass.
