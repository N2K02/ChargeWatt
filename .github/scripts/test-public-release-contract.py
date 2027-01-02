#!/usr/bin/env python3
"""Guard the public release contract without Android builds or credentials."""
from pathlib import Path
import re
import os
import subprocess
import unittest

ROOT = Path(__file__).resolve().parents[2]

class PublicReleaseContract(unittest.TestCase):
    def test_curated_release_notes_are_bounded_and_shared_by_both_channels(self):
        import subprocess
        import release_notes
        source = (ROOT / "RELEASE_NOTES.md").read_bytes()
        validated = release_notes.validate(source, "Experimental")
        stable = release_notes.validate(source, "Stable")
        self.assertNotEqual(validated, stable)
        self.assertNotIn("## Stable", validated)
        self.assertNotIn("## Experimental", stable)
        self.assertGreaterEqual(len(validated.splitlines()), 3)
        build = (ROOT / ".github/workflows/build.yml").read_text()
        self.assertIn("python3 .github/scripts/release_notes.py RELEASE_NOTES.md", build)
        self.assertIn("What's new", build)
        self.assertNotIn("git log", build)
        result = subprocess.run(["python3", str(ROOT / ".github/scripts/release_notes.py"),
                                 str(ROOT / "RELEASE_NOTES.md"), "Experimental"], capture_output=True, text=True, check=True)
        self.assertEqual(validated, result.stdout.rstrip("\n"))
        for bad in (b"", b"- Fixed: only one", b"- raw commit\n- raw commit\n- raw commit",
                    b"- Fixed: A\n- Improved: B\n- Fixed: A",
                    b"- Fixed: A\n- Improved: B\n- Changed: \x00",
                    b"- Added: " + b"a"*4097,
                    source.replace(b"## Experimental", b"## Unknown"),
                    source.replace(b"## Stable", b"## Experimental"),
                    source.replace(b"- Changed:", b"- ") ):
            with self.assertRaises(ValueError):
                release_notes.validate(bad, "Stable")

    def test_valid_other_channel_cannot_hide_invalid_bullets(self):
        import release_notes
        good = b"- Fixed: A\n- Improved: B\n- Changed: C"
        def both(experimental, stable):
            return b"## Experimental\n"+experimental+b"\n\n## Stable\n"+stable
        for invalid in (b"- Fixed: A", b"- Fixed: A\n- Improved: B\n- Fixed: A",
                        b"- Fixed: A\n- Improved: B\n- Changed: \x00",
                        b"- Fixed: A\n- Improved: B\n- Added: "+b"a"*221,
                        b"\n".join(b"- Fixed: "+str(i).encode() for i in range(9))):
            for a,b in ((good,invalid),(invalid,good)):
                with self.assertRaises(ValueError):
                    release_notes.validate(both(a,b),"Experimental")

    def test_token_free_source(self):
        for p in (ROOT / '.github/workflows').glob('*.yml'):
            source = p.read_text()
            self.assertNotIn('secrets.ANDROID_DISTRIBUTION_TOKEN', source, str(p))
            self.assertNotIn('publish-distribution.sh', source, str(p))
        self.assertFalse((ROOT / '.github/scripts/publish-distribution.sh').exists())

    def test_runtime_uses_public_release_adapter(self):
        build = (ROOT / 'app/build.gradle.kts').read_text()
        versions = re.findall(r'\bimplementation\s*\(\s*"dev\.n2k02:updater:([^"]+)"\s*\)', build)
        self.assertEqual(versions, ["0.1.0-exp-3de2e7f2c331"])
        self.assertIn("e43e422e92539bf870eb2dd0bd4e2c20a121e082e5e4bb79f49e06c5e6b4451f", build)
        self.assertIn("0.1.0-exp-504f687a4a62", build)
        self.assertIn("298842d3409e41eabb88a9b21e39bf59fed641d81588f48f4f8a75f93d39d8ed", build)
        self.assertIn('dependsOn(verifySharedUpdateArtifacts)', build)
        self.assertIn('Triple("networkcore-updater", verifiedNetworkCoreVersion, verifiedNetworkCoreSha256)', build)
        self.assertIn('if (artifact == "networkcore") includeModule("dev.n2k02", "networkcore-updater")', (ROOT / 'settings.gradle.kts').read_text())
        self.assertIn('check(selected.none { it.name == "networkcore" })', build)
        self.assertIn('isTransitive = false', build)
        self.assertIn('debugRuntimeClasspath', build)
        self.assertIn('releaseRuntimeClasspath', build)
        self.assertIn('check(actualSha == expectedSha)', build)
        for p in (ROOT / 'app/src').rglob('*.kt'):
            if '/test/' not in str(p):
                self.assertNotIn('publishedSource = PublishedUpdateSource(', p.read_text(), str(p))

    def test_stable_has_one_automatic_trigger(self):
        build = (ROOT / '.github/workflows/build.yml').read_text()
        events = re.search(r'(?m)^on:\n((?:[ \t].*\n)+)', build).group(1)
        self.assertEqual(
            set(re.findall(r'(?m)^  (\w+):', events)),
            {'push', 'pull_request', 'workflow_dispatch'},
        )
        self.assertRegex(events, r'(?m)^  push:\n    branches: \[\s*main\s*\]$')
        self.assertRegex(
            events, r'(?m)^    types: \[opened, synchronize, reopened\]$'
        )
        self.assertNotIn('pull_request_target', build)
        self.assertIn(
            "github.actor != 'dependabot[bot]' && "
            "(github.event_name != 'pull_request' || "
            "(github.event.pull_request.head.repo.full_name == github.repository && "
            "github.event.pull_request.user.login != 'dependabot[bot]'))",
            ' '.join(build.split()),
        )
        self.assertRegex(build, r'(?m)^    permissions:\n      contents: write$')

    def test_dependency_validation_does_not_publish_or_sign(self):
        validation = (ROOT / '.github/workflows/validate-pr.yml').read_text()
        self.assertRegex(validation, r'(?m)^permissions:\n  contents: read\n  packages: read$')
        self.assertIn("persist-credentials: false", validation)
        self.assertIn("testDebugUnitTest", validation)
        self.assertRegex(validation, r'assemble(?:Debug|Release)')
        self.assertNotIn("SIGNING_", validation)
        self.assertNotIn("gh release", validation)

    def test_every_maintainer_pr_publishes_its_experimental_apk(self):
        build = (ROOT / '.github/workflows/build.yml').read_text()
        self.assertIn("- name: Publish stable or experimental APK\n        if: ${{ !(github.event_name == 'workflow_dispatch' && inputs.emulator_smoke) }}\n        env:", build)
        self.assertNotIn("github.head_ref !=", build)

    def test_emulator_smoke_is_manual_opt_in_without_publication(self):
        build = (ROOT / '.github/workflows/build.yml').read_text()
        self.assertRegex(build, r"(?s)      emulator_smoke:\n.*?type: boolean\n.*?default: false")
        for name in ["Enable KVM for startup smoke test","Launch release-signed APK on Android emulator"]:
            step = build.split(f"      - name: {name}\n", 1)[1].split("      - name:", 1)[0]
            self.assertIn("if: ${{ github.event_name == 'workflow_dispatch' && inputs.emulator_smoke }}", step)
        self.assertIn("if: ${{ !(github.event_name == 'workflow_dispatch' && inputs.emulator_smoke) }}", build)
        self.assertIn('script: bash scripts/verify_startup_emulator.sh', build)
        self.assertIn('ui_tour.py', (ROOT / 'scripts/verify_startup_emulator.sh').read_text())
        self.assertIn('apksigner" verify', build)

    def test_both_channels_keep_real_version_metadata(self):
        workflows = [p.read_text() for p in (ROOT / '.github/workflows').glob('*.yml')]
        publishers = [t for t in workflows if '--notes-file release-notes.md' in t or 'body_path: release-notes.md' in t]
        self.assertTrue(publishers)
        for t in publishers:
            self.assertIn('Version code:', t)
            self.assertIn('--prerelease', t)
            self.assertIn('--latest=false', t)
            self.assertRegex(t, r'(make_latest: true|--latest[)\s])')

    def release_version_contract(self, *args, **overrides):
        env = dict(os.environ, APP='ChargeWatt', VERSION='3.5', VERSION_CODE='100172',
                   VERSION_SUFFIX='-experimental.3', APK_NAME='ChargeWatt-3.5-experimental.3',
                   EXPERIMENTAL_TITLE='ChargeWatt 3.5-experimental.3', GITHUB_EVENT_NAME='pull_request')
        env.update(overrides)
        return subprocess.run(['bash', str(ROOT / '.github/scripts/release-version-contract.sh'), *args],
                              env=env, capture_output=True, text=True)

    def test_experimental_gradle_and_signed_gate_use_same_standardized_sequence(self):
        build = (ROOT / '.github/workflows/build.yml').read_text()
        self.assertIn('-PappVersionSuffix="$VERSION_SUFFIX"', build)
        self.assertNotIn('-PappVersionSuffix="$SUFFIX"', build)
        self.assertIn('echo "VERSION_SUFFIX=$suffix"', build)
        self.assertNotIn('suffix="-experimental.$GITHUB_RUN_NUMBER"', build)
        self.assertLess(build.index('experimental_naming.py "$GITHUB_REPOSITORY"'),
                        build.index('release-version-contract.sh expected'))
        self.assertLess(build.index('release-version-contract.sh expected'), build.index('assembleRelease'))
        self.assertIn('BADGING=$("$BT/aapt2" dump badging "$APK_NAME.apk")', build)
        self.assertLess(build.index('apksigner" verify --print-certs'),
                        build.index('release-version-contract.sh verify "$BADGING"'))
        self.assertLess(build.index('release-version-contract.sh verify "$BADGING"'),
                        build.index('scripts/verify_startup_emulator.sh'))
        self.assertIn('tag="experimental-pr-$PR_NUMBER-run-$GITHUB_RUN_NUMBER"', build)
        self.assertIn('version_code.py "$GITHUB_REPOSITORY" "$GITHUB_RUN_NUMBER"', build)

    def test_experimental_manifest_matches_title_and_filename_without_run_number(self):
        result = self.release_version_contract('expected')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), '3.5-experimental.3')
        package = "package: name='dev.n2k02.chargewatt' versionCode='100172' versionName='3.5-experimental.3'"
        self.assertEqual(self.release_version_contract('verify', package).returncode, 0)
        for incorrect in ('3.5-experimental.172', '3.5-experimental.3-debug', '3.4'):
            self.assertNotEqual(self.release_version_contract('verify', package.replace('3.5-experimental.3', incorrect)).returncode, 0)
        self.assertNotEqual(self.release_version_contract('verify', package.replace('100172', '100171')).returncode, 0)
        self.assertNotEqual(self.release_version_contract('verify', package.replace('dev.n2k02.chargewatt', 'wrong.package')).returncode, 0)

    def test_experimental_rejects_missing_sequence_and_inconsistent_label(self):
        for overrides in (
            {'VERSION_SUFFIX': ''}, {'VERSION_SUFFIX': '-experimental.0'},
            {'APK_NAME': 'ChargeWatt-3.5-experimental.4'},
            {'EXPERIMENTAL_TITLE': 'ChargeWatt 3.5-experimental.172'},
        ):
            with self.subTest(overrides=overrides):
                self.assertNotEqual(self.release_version_contract('expected', **overrides).returncode, 0)

    def test_stable_manifest_keeps_release_version_and_allocated_version_code(self):
        for event in ('push', 'workflow_dispatch'):
            with self.subTest(event=event):
                stable = dict(GITHUB_EVENT_NAME=event, VERSION='3.4',
                              VERSION_SUFFIX='', APK_NAME='ChargeWatt-3.4')
                package = "package: name='dev.n2k02.chargewatt' versionCode='100172' versionName='3.4'"
                self.assertEqual(self.release_version_contract('verify', package, **stable).returncode, 0)
                self.assertNotEqual(self.release_version_contract('verify', package.replace('3.4', '3.4-experimental.3'), **stable).returncode, 0)
                self.assertNotEqual(self.release_version_contract('expected', **dict(stable, VERSION_SUFFIX='-experimental.3')).returncode, 0)

if __name__ == '__main__':
    unittest.main()
