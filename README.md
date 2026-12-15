# Attendance AutoFill (Android) — v0.1.0

A tablet-first Android companion for preparing attendance entries from the user's XLSX workbook for Daily Attendance (`com.hsrapps.laborbook`).

## Current status
- Native Kotlin + Jetpack Compose project.
- XLSX document picker and basic workbook/sheet parsing.
- Attendance-code preview mapping: `P` → 1.0×, `P1` → 1.5×, `PP` → 2.0×, `A` → absent, `HALF`/`1/2` → 0.5×.
- Accessibility service is **read-only** and restricted to the target package.
- GitHub Actions debug APK workflow.

## Important limitations
This is a preview prototype, not yet a safe bulk-entry bot. It does not click attendance controls or submit advances. The workbook has multiple block sections and some ambiguous/irregular cells; verify parsed rows before use. Date display currently uses day numbers only; month/year binding and complete cell/date validation are next tasks. Amount extraction is surfaced for review because a cell may contain multiple amounts or notes.

## Build
Open in Android Studio with JDK 17 and Android SDK 35, or run **Actions → Build Attendance AutoFill APK**.

Artifact: `attendance-autofill-debug`

## Tablet setup
1. Install the debug APK.
2. Import a copy of the workbook and check the preview.
3. Open Android Settings → Accessibility → Downloaded apps → Attendance AutoFill helper and enable it only when ready to inspect the target app's visible screen.
4. Open Daily Attendance. The service only reads visible UI text for the target package; it does not tap, edit, or submit anything.

## Privacy
Workbook parsing occurs locally on the tablet. No attendance data is uploaded by this app.
