"""Synthetic dumpsys regression cases; actual service/UI checks still run on the emulator."""
import unittest
from unittest.mock import patch
import reliability as r


class FocusTests(unittest.TestCase):
    def test_live_widget_requires_fresh_structured_reading_and_unique_bounds(self):
        widget={"package":"dev.n2k02.chargewatt","resource-id":"dev.n2k02.chargewatt:id/widget_root",
                "content-desc":"AC charging, 33°, 100%, +4.50 W, +900 mA, 5.00 V","bounds":"[10,20][90,100]"}
        self.assertEqual(r.live_widget_bounds([widget],33,"dev.n2k02.chargewatt"),(10,20,90,100))
        self.assertIsNone(r.live_widget_bounds([widget],36,"dev.n2k02.chargewatt"))
        self.assertIsNone(r.live_widget_bounds([dict(widget,**{"content-desc":"chargeWatt"})],33,"dev.n2k02.chargewatt"))
        self.assertIsNone(r.live_widget_bounds([widget,dict(widget,bounds="[100,20][180,100]")],33,"dev.n2k02.chargewatt"))
        self.assertIsNone(r.live_widget_bounds([dict(widget,package="other",**{"resource-id":"other:id/view"})],33,"dev.n2k02.chargewatt"))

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
        # Grouped Widget screen presents its unique Appearance section first.
        # The tour must still check Automatic refresh on the destination, including scrolling.
        self.assertIn("tap_to Widget display|Appearance\nexpect Automatic refresh", steps)
        self.assertIn("tap_to Widget display|Appearance\nexpect Widget border", steps)
        control = object()
        with patch.object(ui, "wait_for", side_effect=[None, control, None] * 3), patch.object(ui, "tap") as tap:
            self.assertFalse(ui.tap_to("Battery details", "Time to full"))
            self.assertEqual(tap.call_count, 3)
        with patch.object(ui, "wait_for", side_effect=[None, control, None, None, None]), patch.object(ui, "tap") as tap:
            self.assertFalse(ui.tap_to("Battery details", "Time to full"))
            tap.assert_called_once_with(control)

    def test_updater_and_home_transitions_are_verified_before_warm_battery(self):
        import ui_tour as ui
        from pathlib import Path
        steps = Path(__file__).with_name("ui_tour.txt").read_text()
        self.assertIn("tap_to About & updates|Experimental updates\nexpect Experimental updates", steps)
        self.assertIn("tap_to Home|See these readings on your Home screen\nexpect AC charging\nshell dumpsys battery set temp 435", steps)
        for source, destination in [("About & updates", "Experimental updates"), ("Home", "See these readings on your Home screen")]:
            control = object()
            with patch.object(ui, "wait_for", side_effect=[None, control, None, None, control, object()]), patch.object(ui, "tap") as tap:
                self.assertTrue(ui.tap_to(source, destination))
                self.assertEqual(tap.call_count, 2)
            with patch.object(ui, "wait_for", side_effect=[None, control, None] * 3), patch.object(ui, "tap") as tap:
                self.assertFalse(ui.tap_to(source, destination))
                self.assertEqual(tap.call_count, 3)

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

    def test_widget_display_back_requires_a_settings_only_marker(self):
        import xml.etree.ElementTree as ET
        from pathlib import Path
        import ui_tour as ui
        steps = Path(__file__).with_name("ui_tour.txt").read_text().splitlines()
        step = next(line for line in steps if line.startswith("back_to Automatic refresh|"))
        source, destination = step.removeprefix("back_to ").split("|", 1)
        # Real source-screen labels: the old destination is already its page title.
        widget = list(ET.fromstring('<root><node text="Automatic refresh"/><node text="Widget display"/></root>'))
        settings = list(ET.fromstring('<root><node text="Widget display"/><node text="About &amp; updates"/></root>'))
        current = widget
        def wait_for(text, _seconds):
            return ui.find(text)
        with patch.object(ui, "nodes", side_effect=lambda: current), patch.object(ui, "wait_for", side_effect=wait_for), patch.object(ui, "adb") as adb:
            self.assertIsNotNone(ui.find("Widget display"))
            self.assertIsNone(ui.find(destination))
            # Dropped Back input must never be reported as having left the page.
            self.assertFalse(ui.back_to(source, destination))
            self.assertEqual(adb.call_count, 3)
            adb.reset_mock()
            def delayed_back(*_args):
                nonlocal current
                if adb.call_count == 2:
                    current = settings
            adb.side_effect = delayed_back
            self.assertTrue(ui.back_to(source, destination))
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


class ConfigurationEvidenceTests(unittest.TestCase):
    def test_original_focus_failure_preserved_and_captured_before_restore(self):
        events = []
        def command(cmd):
            events.append(cmd)
            return "1.0"
        def fail_wait(probe, label, seconds):
            events.append(label)
            if "before configuration" not in label:
                raise AssertionError(label)
        def capture(out, prefix):
            events.append(prefix)
        with patch.object(r, "shell", side_effect=command), patch.object(r, "wait", side_effect=fail_wait), patch.object(r, "capture_ui_failure", side_effect=capture), patch.object(r.time, "sleep"):
            with self.assertRaisesRegex(AssertionError, "activity left foreground"):
                r.ui_variant("com.example", "output", "Quit")
        self.assertLess(events.index("dark-large-font-failure"), events.index("settings put system font_scale 1.0"))
        self.assertLess(events.index("cmd uimode night no"), events.index("dark-large-font-restore-failure"))

    def test_failed_restoration_still_fails_when_configuration_passes(self):
        with patch.object(r, "shell", return_value="1.0"), patch.object(r, "wait", side_effect=[None, None, AssertionError("restore failed")]), patch.object(r, "tap_target"), patch.object(r, "screenshot"), patch.object(r, "capture_ui_failure") as capture, patch.object(r.time, "sleep"):
            with self.assertRaisesRegex(AssertionError, "restore failed"):
                r.ui_variant("com.example", "output", "Quit")
            self.assertEqual(capture.call_args.args[1], "dark-large-font-restore-failure")

    def test_diagnostic_capture_attempts_all_outputs_if_one_is_unavailable(self):
        from unittest.mock import MagicMock
        out = MagicMock()
        with patch.object(r, "Path", return_value=out), patch.object(r, "shell", side_effect=[OSError("window unavailable"), "activities"]), patch.object(r, "adb", side_effect=["crashes", "logs"]) as adb, patch.object(r, "screenshot") as shot:
            r.capture_ui_failure("output", "failure")
        self.assertEqual(adb.call_count, 2)
        self.assertEqual(out.__truediv__.call_count, 4)
        self.assertEqual(out.__truediv__.return_value.write_text.call_count, 3)
        shot.assert_called_once_with(out, "failure")



class NeutralScreenshotTests(unittest.TestCase):
    def test_pixel_reader_checks_real_png_filter_types(self):
        import struct,zlib
        from neutral_screenshot import sample_png,validate_palette_samples,paeth
        width,height=40,100
        def chunk(tag,body):
            return struct.pack(">I",len(body))+tag+body+struct.pack(">I",zlib.crc32(tag+body))
        previous=bytes(width*3)
        filtered=bytearray()
        for y in range(height):
            color=23 if y<12 or y>=86 else 28
            row=bytes(v for x in range(width) for v in ([16]*3 if 12<=y<85 and x<15 else [color]*3))
            kind=y%5
            filtered.append(kind)
            for x,v in enumerate(row):
                a=row[x-3] if x>=3 else 0
                b=previous[x]
                c=previous[x-3] if x>=3 else 0
                pred=(0,a,b,(a+b)//2,paeth(a,b,c))[kind]
                filtered.append((v-pred)&255)
            previous=row
        header=struct.pack(">IIBBBBB",width,height,8,2,0,0,0)
        png=b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",header)+chunk(b"IDAT",zlib.compress(filtered))+chunk(b"IEND",b"")
        result=validate_palette_samples(sample_png(png))
        self.assertGreater(result["root_fraction"],.3)
        self.assertGreater(result["group_fraction"],.5)

    def test_neutral_groups_and_small_status_colors(self):
        from collections import Counter
        from neutral_screenshot import validate_palette_samples
        samples = {
            "header": Counter({(23,23,23):90,(244,244,244):8,(24,169,91):2}),
            "body": Counter({(16,16,16):55,(28,28,28):32,(244,244,244):10,(24,169,91):3}),
            "navigation": Counter({(32,32,32):51,(41,41,41):40,(54,54,54):4,(244,244,244):5}),
        }
        self.assertGreater(validate_palette_samples(samples)["root_fraction"],.5)
        body_scrim={k:v.copy() for k,v in samples.items()}
        body_scrim["body"]=Counter({(41,41,41):90,(16,16,16):10})
        with self.assertRaises(AssertionError):
            validate_palette_samples(body_scrim)
        for band in samples:
            changed={k:v.copy() for k,v in samples.items()}
            changed[band]=Counter({(13,17,31):90,(244,244,244):10})
            with self.assertRaises(AssertionError):
                validate_palette_samples(changed)

    def test_reject_broad_color_and_missing_card(self):
        from collections import Counter
        from neutral_screenshot import validate_palette_samples
        base={"header":Counter({(23,23,23):100}),"body":Counter({(16,16,16):95,(28,28,28):5}),
              "navigation":Counter({(32,32,32):100})}
        self.assertEqual(validate_palette_samples(base)["group_fraction"],.05)
        base["body"]=Counter({(16,16,16):65,(28,28,28):20,(48,92,166):15})
        with self.assertRaises(AssertionError):
            validate_palette_samples(base)
        base["body"]=Counter({(16,16,16):100})
        with self.assertRaises(AssertionError):
            validate_palette_samples(base)


if __name__ == "__main__":
    unittest.main()
