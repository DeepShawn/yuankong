# TesseraUI Android

This module contains the Android library sources and generated resources from
[TesseraUI v0.6.0](https://github.com/DeepShawn/TesseraUI/tree/099bd7f3d25479fa0f48e6ad17ceac45c58749b7/platforms/android/tessera).
The MIT license is included. The sample gallery and upstream snapshot tests are
omitted. The module builds against the same Compose version as LanCmd.

The integration adds line and padding options to buttons and inputs, and
disabled and long-press states to list items. Tab and tag heights adapt to
the system font size.

When updating, copy upstream `platforms/android/tessera/src/main`, excluding
`com/tesseraui/samples`, and update the source revision here. The Android app's
integration tests exercise the library through its normal screens.
