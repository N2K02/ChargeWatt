"""Synthetic dumpsys regression cases; actual service/UI checks still run on the emulator."""
import unittest
from unittest.mock import patch
import reliability as r


class FocusTests(unittest.TestCase):
    def test_current_focus(self):
        text = "  mCurrentFocus=Window{f00 u0 com.example/.MainActivity}\n  mFocusedApp=ActivityRecord{old u0 com.other/.Main t4}\n"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), ("com.example", True))

    def test_current_focus_other_package_does_not_match_prefix(self):
        text = "  mCurrentFocus=Window{f00 u0 com.example.other/.Main}\n"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), ("com.example.other", True))

    def test_history_and_missing_fields_are_not_current(self):
        text = "  ActivityRecord{abc u0 com.example/.Main}\n  mLastFocusedApp=ActivityRecord{abc u0 com.example/.Main}"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), (None, False))

    def test_explicit_null_never_falls_back(self):
        with patch.object(r, "shell", return_value="  mCurrentFocus=null") as call:
            self.assertIsNone(r.focus())
            call.assert_called_once_with("dumpsys window")

    def test_ambiguous_records_fail_closed(self):
        text = "  mCurrentFocus=Window{f00 u0 com.example/.Main}\n  mCurrentFocus=Window{f01 u0 com.other/.Main}"
        self.assertEqual(r.active_package(text, "mCurrentFocus"), (None, True))

    def test_full_window_then_top_resumed_when_current_field_unavailable(self):
        data = ["  mFocusedApp=ActivityRecord{abc u0 com.old/.Main}",
                "    topResumedActivity=ActivityRecord{def u0 com.example/.Main t1}"]
        with patch.object(r, "shell", side_effect=data):
            self.assertEqual(r.focus(), "com.example")

    def test_full_window_preferred_over_resumed_activity(self):
        with patch.object(r, "shell", return_value="  mCurrentFocus=Window{abc u0 com.android.launcher3/.Launcher}") as call:
            self.assertEqual(r.focus(), "com.android.launcher3")
            call.assert_called_once_with("dumpsys window")


class NavigationTests(unittest.TestCase):
    def test_prefers_enabled_clickable_exact_control(self):
        import xml.etree.ElementTree as ET
        import ui_tour as ui
        root = ET.fromstring('<root><node text="Settings" clickable="true" enabled="true"/><node text="Settings" clickable="false"/></root>')
        with patch.object(ui, "nodes", return_value=list(root)):
            self.assertIs(ui.find("Settings"), root[0])

    def test_missing_tap_is_retried_until_destination_not_before(self):
        import ui_tour as ui
        control = object()
        destination = object()
        with patch.object(ui, "wait_for", side_effect=[None, control, None, None, control, destination]), patch.object(ui, "tap") as tap:
            self.assertTrue(ui.tap_to("Settings", "Widget display"))
            self.assertEqual(tap.call_count, 2)

    def test_battery_details_retries_lost_tap_and_requires_actual_destination(self):
        import ui_tour as ui
        from pathlib import Path
        steps = Path(__file__).with_name("ui_tour.txt").read_text()
        self.assertIn("tap_to Battery details|Time to full\nexpect Time to full", steps)
        self.assertIn("tap_to Widget display|Automatic refresh\nexpect Automatic refresh", steps)
        control = object()
        with patch.object(ui, "wait_for", side_effect=[None, control, None] * 3), patch.object(ui, "tap") as tap:
            self.assertFalse(ui.tap_to("Battery details", "Time to full"))
            self.assertEqual(tap.call_count, 3)
        with patch.object(ui, "wait_for", side_effect=[None, control, None, None, None]), patch.object(ui, "tap") as tap:
            self.assertFalse(ui.tap_to("Battery details", "Time to full"))
            tap.assert_called_once_with(control)

    def test_no_tap_when_destination_already_visible(self):
        import ui_tour as ui
        with patch.object(ui, "wait_for", return_value=object()), patch.object(ui, "tap") as tap:
            self.assertTrue(ui.tap_to("Settings", "Widget display"))
            tap.assert_not_called()

    def test_missing_destination_fails_closed(self):
        import ui_tour as ui
        with patch.object(ui, "wait_for", return_value=None), patch.object(ui, "tap") as tap:
            self.assertFalse(ui.tap_to("Settings", "Widget display"))
            tap.assert_not_called()


class BackTests(unittest.TestCase):
    def test_retry_only_while_source_still_visible(self):
        import ui_tour as ui
        with patch.object(ui, "wait_for", side_effect=[object(), None, object(), object()]), patch.object(ui, "adb") as adb:
            self.assertTrue(ui.back_to("Source", "Destination"))
            self.assertEqual(adb.call_count, 2)

    def test_wrong_page_does_not_retry(self):
        import ui_tour as ui
        with patch.object(ui, "wait_for", side_effect=[object(), None, None]), patch.object(ui, "adb") as adb:
            self.assertFalse(ui.back_to("Source", "Destination"))
            adb.assert_called_once_with("shell", "input", "keyevent", "KEYCODE_BACK")

    def test_missing_source_fails_without_back(self):
        import ui_tour as ui
        with patch.object(ui, "wait_for", return_value=None), patch.object(ui, "adb") as adb:
            self.assertFalse(ui.back_to("Source", "Destination"))
            adb.assert_not_called()


if __name__ == "__main__":
    unittest.main()
