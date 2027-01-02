## Experimental
- Improved: Rust widget comparisons reject current and power unit changes before rounding work.
- Improved: Voltage and temperature comparisons run only when the primary reading can still be reused.
- Added: Regression tests for unit boundaries, missing readings and small changes.

## Stable
- Improved: Adaptive refresh and charger-specific learning use the Rust battery engine.
- Improved: The widget avoids unnecessary redraws when the visible battery readings do not change.
- Improved: Charger type, battery range and temperature insights use consistent classification.
- Changed: App controls and the default widget adapt to system colors; explicitly chosen widget styles remain unchanged.
- Improved: App update checks, verified APK downloads and neutral update panels with system accents.
