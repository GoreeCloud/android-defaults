# Package Dock — launcher icon candidate

Status: **review only — not approved, not active**. No manifest or production resource changes.

An incoming arrow lands in an open package tray, communicating installation without a shield, checkmark, or claim of trust. The graphic uses existing GoreeCloud UI Moss tokens: light brand #326B42, light on-brand #FFFFFF, light brand-container #D5F3D9, dark brand #A9E0B3. Source: `gc-ui-compose/src/main/java/com/goreecloud/ui/material3/GeneratedGoreePalettes.kt`, blob 7bfd9551dcdd030895613c3fe58b45125cbdc5a3. No new official color assignment.

Review assets: candidate.svg (rounded tile preview only), three 108dp vector layers in drawable/, and adaptive icon reference in mipmap-anydpi-v26/. These are outside app/src/main/res; no current launcher change. Foreground geometry is intentionally centered and conservatively bounded to the 66dp circular safe zone. Monochrome preserves the same geometry. No imported APK assets, network access or dependencies.

After founder approval, review native mask shapes, 48dp/32dp legibility, themed icon rendering, foreground contrast, and resource compilation; move approved layers into the app resources, wire icon/roundIcon, and qualify on disposable emulator and authorized physical device with standard source/consent/deployment gates. Do not wire this candidate automatically or claim official status. Android adaptive icon guidance: https://developer.android.com/develop/ui/compose/system/icon_design_adaptive
