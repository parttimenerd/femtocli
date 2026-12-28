#!/usr/bin/env python3
"""
Bump version and deploy femtocli library.

This script:
1. Reads the current version from pom.xml
2. Bumps the version (major/minor/patch)
3. Updates pom.xml with new version
4. Runs tests
5. Builds the package
6. Optionally deploys to Maven Central
7. Creates a git tag and commits the changes

Minimal artifact release:
- The minimal artifact is published as a separate artifactId: `femtocli-minimal`
- It is built by copying the repository into a temporary folder and patching pom.xml
  (artifactId + minimal compiler flags), then deploying from there.
"""

import re
import sys
import subprocess
import argparse
import shutil
import tempfile
from pathlib import Path
from typing import Tuple, Optional


class VersionBumper:
    def __init__(self, project_root: Path):
        self.project_root = project_root
        self.pom_xml = project_root / "pom.xml"
        self.readme = project_root / "README.md"
        self.changelog = project_root / "CHANGELOG.md"
        self.backup_dir = project_root / ".release-backup"
        self.backups_created = False

        # examples module (kept in sync with root version)
        self.examples_pom_xml = project_root / "examples" / "pom.xml"

    def get_current_version(self) -> str:
        """Extract current version from pom.xml"""
        pom_content = self.pom_xml.read_text()
        match = re.search(r'<version>([\d.]+)</version>', pom_content)
        if not match:
            raise ValueError("Could not find version in pom.xml")
        return match.group(1)

    def parse_version(self, version: str) -> Tuple[int, int, int]:
        """Parse version string into (major, minor, patch)"""
        parts = version.split('.')
        if len(parts) != 3:
            raise ValueError(f"Invalid version format: {version}")
        return tuple(map(int, parts))

    def bump_minor(self, version: str) -> str:
        """Bump minor version (e.g., 0.0.0 -> 0.1.0)"""
        major, minor, patch = self.parse_version(version)
        return f"{major}.{minor + 1}.0"

    def bump_major(self, version: str) -> str:
        """Bump major version (e.g., 0.0.0 -> 1.0.0)"""
        major, minor, patch = self.parse_version(version)
        return f"{major + 1}.0.0"

    def bump_patch(self, version: str) -> str:
        """Bump patch version (e.g., 0.0.0 -> 0.0.1)"""
        major, minor, patch = self.parse_version(version)
        return f"{major}.{minor}.{patch + 1}"

    def update_pom_xml(self, old_version: str, new_version: str):
        """Update version in pom.xml"""
        content = self.pom_xml.read_text()
        # Replace first occurrence (project version)
        content = content.replace(
            f'<version>{old_version}</version>',
            f'<version>{new_version}</version>',
            1
        )
        self.pom_xml.write_text(content)
        print(f"✓ Updated pom.xml: {old_version} -> {new_version}")

    def update_readme(self, old_version: str, new_version: str):
        """Update version in README.md"""
        if not self.readme.exists():
            print(f"⚠ README.md not found at {self.readme}, skipping README update")
            return
        content = self.readme.read_text()
        # every femtocli / femtocli-minimal dependency snippet, whatever version it currently shows
        # (a stale or hand-edited README must not stay behind)
        content = re.sub(
            r'(<artifactId>femtocli(?:-minimal)?</artifactId>\s*<version>)[^<]+(</version>)',
            lambda m: m.group(1) + new_version + m.group(2),
            content
        )
        self.readme.write_text(content)
        print(f"✓ Updated README.md: {old_version} -> {new_version}")

    # -------------------------
    # README directive rendering
    # -------------------------

    _DIRECTIVE_RE = re.compile(r"<!--\s*@femtocli:(?P<kind>[a-zA-Z0-9_-]+)\s*(?P<attrs>[^>]*)-->")
    _END_MARKER_RE = re.compile(r"<!--\s*@femtocli:end\s*-->")

    def render_readme_directives(self, *, readme_path: Optional[Path] = None, check: bool = True) -> bool:
        """Render README directives in-place.

        A directive expands to a *block* of markdown delimited by:

            <!-- @femtocli:<kind> ... -->
            ... generated content ...
            <!-- @femtocli:end -->

        Only the content between the directive line and the end marker is replaced.

        Directives:
        - include-java: include the contents of a Java file
          <!-- @femtocli:include-java path="examples/src/main/java/.../QuickStart.java" -->
          <!-- @femtocli:end -->

          Optional:
          - region="name" to include only a region delimited by:
              // region name
              // endregion name

        - run-java: run an example main class and embed its stdout/stderr

          Class name:
          - Use a fully-qualified class name:
              <!-- @femtocli:run-java class="me.bechberger.femtocli.examples.QuickStart" args="--help" -->
          - Or use a short name (auto-prefixed with "me.bechberger.femtocli.examples."):
              <!-- @femtocli:run-java class="QuickStart" args="--help" -->

          Args:
          - As a single string (shell-split):
              <!-- @femtocli:run-java class="QuickStart" args="greet --name=World --count=1" -->
          - Or as a JSON array of strings (no quoting ambiguity):
              <!-- @femtocli:run-java class="QuickStart" args=["greet","--name=World","--count=1"] -->

          Optional attributes:
          - should_err="true": expect the command to fail (exit with non-zero code)
              <!-- @femtocli:run-java class="DidYouMean" args=["--input_file", "test.txt"] should_err="true" -->

          The rendered output uses a single `sh` code fence and starts with a
          copy/pastable command line using `./examples/run.sh`.

        Notes:
        - Errors are embedded if check=False; if check=True, the renderer fails fast.
        - Use should_err="true" for examples that demonstrate error handling or validation.

        Returns True if the README changed.
        """
        target = readme_path or self.readme
        if not target.exists():
            raise FileNotFoundError(target)

        original = target.read_text()

        # Ensure the current workspace build of femtocli is available to the examples module.
        # The examples/pom.xml depends on ${project.version}, so installing here guarantees
        # that README rendering uses the current sources (not a previously released version).
        self.run_command(['mvn', '-q', 'install', '-DskipTests'], 'Installing femtocli (for README rendering)', cwd=self.project_root)

        # Always rebuild the examples project so README output stays in sync with sources.
        # This prevents stale jar output if example mains / help text changes.
        self.run_command(['mvn', '-q', 'package'], 'Packaging examples (for README rendering)', cwd=self.project_root / 'examples')

        def parse_attrs(s: str) -> dict:
            """Parse directive attributes.

            Supported forms:
            - key="value" (default)
            - args=["a","b c","--flag"]  (JSON array of strings)

            Notes:
            - If both args="..." and args=[...] are present, the array form wins.
            - This is intentionally small/safe and not a full HTML attribute parser.
            """
            attrs: dict = {}

            # 1) key="value" pairs
            for m in re.finditer(r'(\w+)\s*=\s*"((?:\\.|[^"])*)"', s):
                k = m.group(1)
                v = m.group(2)
                v = v.replace('\\"', '"').replace('\\n', '\n').replace('\\t', '\t')
                attrs[k] = v

            # 2) args=[...] JSON array (allows spaces without shell quoting rules)
            m = re.search(r'\bargs\s*=\s*(\[[^\]]*\])', s)
            if m:
                import json
                try:
                    parsed = json.loads(m.group(1))
                except json.JSONDecodeError as e:
                    raise ValueError(f"args must be valid JSON array: {e}")
                if not isinstance(parsed, list) or not all(isinstance(x, str) for x in parsed):
                    raise ValueError("args must be a JSON array of strings")
                attrs['args'] = parsed

            return attrs

        def fence(lang: str, body: str) -> str:
            body = body.replace('\r\n', '\n')
            if not body.endswith('\n'):
                body += '\n'
            return f"```{lang}\n{body}```\n"

        def include_java(attrs: dict) -> str:
            rel = attrs.get('path')
            if not rel:
                raise ValueError("include-java directive requires path=\"...\"")
            p = (self.project_root / rel).resolve()
            if not p.exists():
                raise FileNotFoundError(p)
            content = p.read_text()

            region = attrs.get('region')
            if region:
                content = self._extract_region(content, region, path=p)

            content = content.strip('\n') + '\n'
            return fence('java', content)

        def run_java(attrs: dict) -> str:
            cls = attrs.get('class')
            if not cls:
                raise ValueError("run-java directive requires class=\"...\"")

            # Allow short class names for examples (e.g. "QuickStart") by auto-prefixing.
            if '.' not in cls:
                fqcn = f"me.bechberger.femtocli.examples.{cls}"
            else:
                fqcn = cls

            args = attrs.get('args', '')
            if isinstance(args, list):
                argv = args
            else:
                args_str = str(args).strip()
                import shlex
                argv = shlex.split(args_str) if args_str else []

            timeout_s = int(attrs.get('timeoutSeconds', '20'))
            should_err = attrs.get('should_err', '').lower() == 'true'

            # Rendered command line should match what users can run.
            shown_cmd = ['./examples/run.sh', cls] + argv

            # Execute via `sh` so run.sh doesn't need the executable bit set.
            run_sh = (self.project_root / 'examples' / 'run.sh')
            if not run_sh.exists():
                raise FileNotFoundError(run_sh)

            exec_cmd = ['sh', str(run_sh)] + ([] if attrs.get('mode') != 'agent' else ['--agent'])
            exec_cmd += [cls] + argv

            res = subprocess.run(
                exec_cmd,
                cwd=self.project_root / 'examples',
                capture_output=True,
                text=True,
                timeout=timeout_s,
            )
            out = (res.stdout or '') + (res.stderr or '')

            # If should_err=true, verify that the command actually failed
            if should_err and res.returncode == 0:
                raise RuntimeError(f"run-java expected non-zero exit code but got 0: {' '.join(exec_cmd)}")

            # If should_err=false (default), fail on non-zero exit code when check=True
            if not should_err and res.returncode != 0 and check:
                raise RuntimeError(f"run-java failed: {' '.join(exec_cmd)}\n{out}")

            body = '> ' + ' '.join(shown_cmd) + '\n' + out
            return fence('sh', body)

        # Block-based replacement: only replace content between directive and <!-- @femtocli:end -->
        block_re = re.compile(
            r'(?P<start><!--\s*@femtocli:(?P<kind>[a-zA-Z0-9_-]+)\s*(?P<attrs>[^>]*)-->)\s*\n'
            r'(?P<body>.*?)'
            r'(?P<end><!--\s*@femtocli:end\s*-->)',
            re.DOTALL,
        )

        def render_kind(kind: str, attrs: dict) -> str:
            if kind == 'include-java':
                return include_java(attrs)
            if kind == 'run-java':
                return run_java(attrs)
            raise ValueError(f"Unknown directive kind: {kind}")

        def replace_block(m: re.Match) -> str:
            kind = m.group('kind')
            attrs = parse_attrs(m.group('attrs') or '')
            try:
                new_body = render_kind(kind, attrs)
            except Exception as e:
                if check:
                    raise
                new_body = fence('text', f"[femtocli] directive error ({kind}): {e}\n")
            return m.group('start') + "\n" + new_body + m.group('end')

        rendered = re.sub(block_re, replace_block, original)

        if rendered != original:
            target.write_text(rendered)
            print(f"✓ Rendered README directives in {target}")
            return True
        return False

    # -------------------------
    # END README directive rendering
    # -------------------------

    def update_examples_pom_xml(self, old_version: str, new_version: str):
        """Update version in examples/pom.xml (module version + dependency version)."""
        if not self.examples_pom_xml.exists():
            print(f"⚠ examples/pom.xml not found at {self.examples_pom_xml}, skipping examples update")
            return

        content = self.examples_pom_xml.read_text()

        # 1) Replace the first <version>...</version> (the examples project version)
        content = content.replace(
            f'<version>{old_version}</version>',
            f'<version>{new_version}</version>',
            1
        )

        # 2) Replace any remaining occurrences (dependency versions)
        content = content.replace(
            f'<version>{old_version}</version>',
            f'<version>{new_version}</version>'
        )

        self.examples_pom_xml.write_text(content)
        print(f"✓ Updated examples/pom.xml: {old_version} -> {new_version}")

    def show_version_diff(self, old_version: str, new_version: str):
        """Show what would change in version files"""
        print("\n📝 File changes preview:")
        print(f"\n  pom.xml:")
        print(f"    - <version>{old_version}</version>")
        print(f"    + <version>{new_version}</version>")

        print(f"\n  README.md:")
        print(f"    - <version>{old_version}</version>")
        print(f"    + <version>{new_version}</version>")

    def show_changelog_diff(self, version: str):
        """Show what would change in CHANGELOG.md"""
        if not self.changelog.exists():
            print("\n  CHANGELOG.md: (file does not exist)")
            return

        from datetime import datetime
        today = datetime.now().strftime('%Y-%m-%d')

        # Get the Unreleased entry
        entry = self.get_changelog_entry(version)

        print(f"\n  CHANGELOG.md:")
        print(f"    - ## [Unreleased]")
        print(f"    + ## [Unreleased]")
        print(f"    + ")
        print(f"    + ### Added")
        print(f"    + ### Changed")
        print(f"    + ")
        print(f"    + ## [{version}] - {today}")

        if entry:
            # Show first few lines of content that will move to new version
            lines = entry.split('\n')[:5]
            for line in lines:
                if line.strip():
                    truncated = line[:70] + ('...' if len(line) > 70 else '')
                    print(f"    + {truncated}")

    def get_changelog_entry(self, version: str) -> str:
        """Extract changelog entry for Unreleased section"""
        if not self.changelog.exists():
            return ""

        content = self.changelog.read_text()

        # Look for [Unreleased] section
        unreleased_match = re.search(
            r'## \[Unreleased\]\s*\n(.*?)(?=\n## \[|$)',
            content,
            re.DOTALL
        )

        if unreleased_match:
            entry = unreleased_match.group(1).strip()
            return entry

        return ""

    def get_version_changelog_entry(self, version: str) -> str:
        """Extract changelog entry for a specific released version"""
        if not self.changelog.exists():
            return ""

        content = self.changelog.read_text()

        # Look for specific version section
        version_pattern = rf'## \[{re.escape(version)}\][^\n]*\n(.*?)(?=\n## \[|$)'
        version_match = re.search(version_pattern, content, re.DOTALL)

        if version_match:
            entry = version_match.group(1).strip()
            # Remove empty section headers (headers with no content after them)
            lines = []
            header = None
            for line in entry.split('\n'):
                if line.startswith('###'):
                    header = line
                    continue
                if line.strip():
                    if header:
                        lines.append(header)
                        header = None
                    lines.append(line)

            return '\n'.join(lines) if lines else ""

        return ""

    def validate_changelog(self, version: str) -> bool:
        """Validate that changelog has entries for the version"""
        entry = self.get_changelog_entry(version)
        if not entry or len(entry) < 20:
            print("\n❌ ERROR: CHANGELOG.md must have content in [Unreleased] section")
            print("\nPlease add your changes to CHANGELOG.md under [Unreleased]:")
            print("  ### Added")
            print("  - New feature 1")
            print("  ### Changed")
            print("  - Change 1")
            print("  ### Fixed")
            print("  - Bug fix 1")
            return False
        return True

    def update_changelog(self, version: str):
        """Update CHANGELOG.md to release the Unreleased section"""
        if not self.changelog.exists():
            print("⚠ No CHANGELOG.md found, skipping")
            return

        content = self.changelog.read_text()

        # Get today's date
        from datetime import datetime
        today = datetime.now().strftime('%Y-%m-%d')

        # Replace [Unreleased] with version and add new Unreleased section
        unreleased_pattern = r'## \[Unreleased\]'
        version_section = f'## [Unreleased]\n\n### Added\n### Changed\n### Deprecated\n### Removed\n### Fixed\n### Security\n\n## [{version}] - {today}'

        content = re.sub(unreleased_pattern, version_section, content, count=1)

        # Update comparison links at bottom
        old_unreleased = re.search(r'\[Unreleased\]: (.+)/compare/v([\d.]+)\.\.\.HEAD', content)
        if old_unreleased:
            base_url = old_unreleased.group(1)
            old_version = old_unreleased.group(2)

            new_links = f'[Unreleased]: {base_url}/compare/v{version}...HEAD\n[{version}]: {base_url}/compare/v{old_version}...v{version}'
            content = re.sub(
                r'\[Unreleased\]: .+',
                new_links,
                content
            )

        self.changelog.write_text(content)
        print(f"✓ Updated CHANGELOG.md for version {version}")

    def create_github_release(self, version: str) -> bool:
        """Create GitHub release using gh CLI and CHANGELOG.md.

        Returns True on success, False when the release could not be created,
        for example because the GitHub CLI is unavailable or unauthenticated.
        """
        tag = f'v{version}'

        # Check if gh CLI is available
        try:
            subprocess.run(['gh', '--version'], capture_output=True, check=True)
        except (subprocess.CalledProcessError, FileNotFoundError):
            print("⚠ GitHub CLI (gh) not found. Skipping GitHub release creation.")
            print("  Install with: brew install gh  (macOS)")
            print("  Or visit: https://cli.github.com/")
            return False

        # Check authentication for github.com specifically.
        # `gh auth status` without `-h github.com` can behave inconsistently when
        # multiple hosts are configured, while release creation always targets GitHub.
        try:
            result = subprocess.run(
                ['gh', 'auth', 'status', '-h', 'github.com'],
                capture_output=True,
                text=True,
            )
            if result.returncode != 0:
                token_result = subprocess.run(
                    ['gh', 'auth', 'token'],
                    capture_output=True,
                    text=True,
                )
                if token_result.returncode != 0 or not token_result.stdout.strip():
                    print("⚠ GitHub CLI not authenticated for github.com. Run: gh auth login")
                    return False
        except Exception:
            print("⚠ Could not check GitHub CLI auth status")
            return False

        # Get changelog entry for this specific version (after it's been released in CHANGELOG.md)
        changelog_entry = self.get_version_changelog_entry(version)
        if not changelog_entry:
            changelog_entry = f"Release {version}\n\nSee [CHANGELOG.md](https://github.com/parttimenerd/femtocli/blob/main/CHANGELOG.md) for details."

        # Format release notes
        release_notes = f"""
{changelog_entry}

## Installation

### Maven
```xml
<dependency>
    <groupId>me.bechberger.util</groupId>
    <artifactId>femtocli</artifactId>
    <version>{version}</version>
</dependency>
```

### Download JAR
Download `femtocli.jar` from the assets below.
"""

        # Create release notes file
        notes_file = self.project_root / '.release-notes.md'
        notes_file.write_text(release_notes)

        try:
            # Build jar paths
            jar_path = self.project_root / 'target' / 'femtocli.jar'
            minimal_path = self.project_root / 'target' / 'femtocli-minimal.jar'

            assets = []
            if jar_path.exists():
                assets.append(str(jar_path) + '#femtocli.jar')
            else:
                print(f"⚠ JAR not found at {jar_path}")

            if minimal_path.exists():
                assets.append(str(minimal_path) + '#femtocli-minimal.jar')
            else:
                print(f"⚠ Minimal JAR not found at {minimal_path}")

            create_cmd = ['gh', 'release', 'create', tag,
                          '--title', f'Release {version}',
                          '--notes-file', str(notes_file)] + assets
            if not assets:
                print("⚠ No JAR assets found, creating release without assets")

            # If the release already exists (e.g. rerun), fall back to uploading assets.
            try:
                self.run_command(create_cmd, f"Creating GitHub release {tag}")
            except SystemExit:
                if assets:
                    upload_cmd = ['gh', 'release', 'upload', tag, '--clobber'] + assets
                    self.run_command(upload_cmd, f"Uploading GitHub release assets for {tag}")
                else:
                    raise
            return True
        finally:
            # Clean up notes file
            if notes_file.exists():
                notes_file.unlink()

    def create_backups(self):
        """Create backups of files that will be modified"""
        import shutil

        self.backup_dir.mkdir(exist_ok=True)

        files_to_backup = [
            (self.pom_xml, "pom.xml"),
            (self.readme, "README.md"),
            (self.changelog, "CHANGELOG.md"),
            (self.examples_pom_xml, "examples-pom.xml"),
        ]

        for file, backup_name in files_to_backup:
            if file.exists():
                backup_file = self.backup_dir / backup_name
                shutil.copy2(file, backup_file)

        self.backups_created = True
        print("✓ Created backups of files")

    def restore_backups(self):
        """Restore files from backup"""
        import shutil

        if not self.backups_created or not self.backup_dir.exists():
            return

        print("\n⚠️  Restoring files from backup...")

        files_to_restore = [
            (self.backup_dir / "pom.xml", self.pom_xml),
            (self.backup_dir / "README.md", self.readme),
            (self.backup_dir / "CHANGELOG.md", self.changelog),
            (self.backup_dir / "examples-pom.xml", self.examples_pom_xml),
        ]

        for backup_file, original_file in files_to_restore:
            if backup_file.exists():
                # Ensure parent exists for nested paths like examples/pom.xml
                original_file.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(backup_file, original_file)
                print(f"  ✓ Restored {original_file}")

        print("✓ All files restored from backup")

    def cleanup_backups(self):
        """Remove backup directory"""
        import shutil

        if self.backup_dir.exists():
            shutil.rmtree(self.backup_dir)
            print("✓ Cleaned up backups")

    def run_command(self, cmd: list, description: str, check=True, cwd: Optional[Path] = None) -> subprocess.CompletedProcess:
        """Run a shell command"""
        print(f"\n→ {description}...")
        print(f"  $ {' '.join(cmd)}")
        result = subprocess.run(cmd, cwd=(cwd or self.project_root), capture_output=True, text=True)

        if result.returncode != 0 and check:
            print(f"✗ Failed: {description}")
            print(f"  stdout: {result.stdout}")
            print(f"  stderr: {result.stderr}")

            # Restore backups on failure
            self.restore_backups()

            print("\n❌ Release failed. All changes have been reverted.")
            sys.exit(1)

        print(f"✓ {description}")
        return result

    def run_tests(self):
        """Run Maven tests"""
        self.run_command(
            ['mvn', 'clean', 'test'],
            "Running tests"
        )

    def build_package(self):
        """Build Maven package"""
        self.run_command(
            ['mvn', 'clean', 'package'],
            "Building package"
        )
        # Enforce jar size after building the normal artifact.
        self._enforce_jar_size_limits()

    def _copy_repo_to_temp(self) -> Path:
        """Copy the repository to a temporary folder for the minimal build."""
        tmp = Path(tempfile.mkdtemp(prefix="femtocli-minimal-"))
        ignore = shutil.ignore_patterns(
            ".git", ".idea", ".mvn", "target", ".release-backup", "__pycache__", ".release-notes.md"
        )
        shutil.copytree(self.project_root, tmp / "repo", dirs_exist_ok=True, ignore=ignore)
        return tmp / "repo"

    def _prepare_minimal_workspace(self) -> tuple[Path, Path]:
        """Create and patch a temp workspace for building/testing/deploying the minimal artifact."""
        tmp_repo = self._copy_repo_to_temp()
        tmp_pom = tmp_repo / 'pom.xml'
        self._patch_pom_for_minimal(tmp_pom)
        return tmp_repo, tmp_pom

    def build_minimal(self):
        """Build the minimal artifact (as separate artifactId) in a temp workspace.

        Copies the resulting jar into this repo's target/ folder as:
        - target/femtocli-minimal.jar
        """
        tmp_repo, _ = self._prepare_minimal_workspace()
        try:
            self.run_command(
                ['mvn', 'clean', 'package', '-P', 'minimal'],
                "Building minimal artifact (temp workspace)",
                cwd=tmp_repo
            )

            # Copy resulting jar back into this repo's target/ as a convenience.
            out_target = self.project_root / 'target'
            out_target.mkdir(parents=True, exist_ok=True)

            # Prefer the project jar name (usually femtocli-minimal-<version>.jar).
            built_jars = sorted((tmp_repo / 'target').glob('*.jar'))
            chosen = None
            for p in built_jars:
                # avoid sources/javadoc jars if present
                if p.name.endswith('-sources.jar') or p.name.endswith('-javadoc.jar'):
                    continue
                if p.name.startswith('femtocli-minimal') and p.name.endswith('.jar'):
                    chosen = p
                    break
            if chosen is None:
                # fallback: any non-sources/javadoc jar
                chosen = next((p for p in built_jars if not (p.name.endswith('-sources.jar') or p.name.endswith('-javadoc.jar'))), None)

            if chosen is None:
                raise RuntimeError("Minimal build succeeded but no jar was found in temp target/")

            dest = out_target / 'femtocli-minimal.jar'
            shutil.copy2(chosen, dest)
            print(f"✓ Wrote minimal jar to {dest}")

            # Enforce jar size after writing the minimal artifact.
            self._enforce_jar_size_limits()

        finally:
            shutil.rmtree(tmp_repo.parent, ignore_errors=True)

    def test_minimal(self):
        """Run tests while compiling with minimal settings (temp workspace)."""
        tmp_repo, _ = self._prepare_minimal_workspace()
        try:
            self.run_command(
                ['mvn', 'clean', 'test', '-P', 'minimal'],
                "Running tests (minimal build, temp workspace)",
                cwd=tmp_repo
            )
        finally:
            shutil.rmtree(tmp_repo.parent, ignore_errors=True)

    def deploy_release(self, include_minimal: bool):
        """Deploy to Maven Central, publishing both 'femtocli' and 'femtocli-minimal'."""
        # 1) Deploy normal artifact
        self.run_command(
            ['mvn', 'clean', 'deploy', '-P', 'release'],
            "Deploying to Maven Central (main artifact)",
            cwd=self.project_root
        )

        if not include_minimal:
            return

        # 2) Deploy minimal artifact from temp workspace
        tmp_repo, _ = self._prepare_minimal_workspace()
        try:
            self.run_command(
                ['mvn', 'clean', 'deploy', '-P', 'release,minimal'],
                "Deploying to Maven Central (minimal artifact)",
                cwd=tmp_repo
            )
        finally:
            shutil.rmtree(tmp_repo.parent, ignore_errors=True)

    def git_commit(self, version: str):
        """Commit version changes"""
        self.run_command(
            ['git', 'add', 'pom.xml', 'README.md', 'CHANGELOG.md', 'examples/pom.xml'],
            "Staging files"
        )
        self.run_command(
            ['git', 'commit', '-m', f'Bump version to {version}'],
            "Committing changes"
        )

    def git_tag(self, version: str):
        """Create git tag"""
        tag = f'v{version}'
        self.run_command(
            ['git', 'tag', '-a', tag, '-m', f'Release {version}'],
            f"Creating tag {tag}"
        )

    def git_push(self, push_tags: bool = True):
        """Push changes and tags"""
        self.run_command(
            ['git', 'push'],
            "Pushing commits"
        )
        if push_tags:
            self.run_command(
                ['git', 'push', '--tags'],
                "Pushing tags"
            )

    def _patch_pom_for_minimal(self, pom_path: Path):
        """Patch pom.xml in-place for minimal publication as a separate artifactId.

        Changes:
        - artifactId: femtocli -> femtocli-minimal (first occurrence only)
        - ensure a `minimal` Maven profile exists that strips debug symbols

        Note: this is applied only in a temporary workspace created by the release script.
        """
        content = pom_path.read_text()

        # Replace only the first occurrence (the project's artifactId)
        content = content.replace(
            '<artifactId>femtocli</artifactId>',
            '<artifactId>femtocli-minimal</artifactId>',
            1,
        )

        # Ensure minimal profile exists
        if '<id>minimal</id>' not in content:
            minimal_profile = """
        <profile>
            <id>minimal</id>
            <build>
                <plugins>
                    <plugin>
                        <groupId>org.apache.maven.plugins</groupId>
                        <artifactId>maven-compiler-plugin</artifactId>
                        <configuration>
                            <debug>false</debug>
                            <parameters>false</parameters>
                            <compilerArgs>
                                <arg>-g:none</arg>
                            </compilerArgs>
                        </configuration>
                    </plugin>
                </plugins>
            </build>
        </profile>
"""
            if '</profiles>' in content:
                content = content.replace('</profiles>', minimal_profile + '    </profiles>', 1)
            else:
                # Insert a new profiles section before </project>
                content = content.replace(
                    '</project>',
                    f'    <profiles>{minimal_profile}    </profiles>\n</project>',
                    1,
                )

        pom_path.write_text(content)

    # Size limits (in bytes) for guarding against accidental bloat.
    # Note: thresholds are in KiB (1024 bytes).
    _NORMAL_JAR_MAX_BYTES = 84 * 1024
    _MINIMAL_JAR_MAX_BYTES = 64 * 1024

    def _enforce_jar_size_limits(self):
        """Fail fast if produced jars exceed expected size limits."""
        def check(path: Path, max_bytes: int, label: str):
            if not path.exists():
                # Only enforce when the artifact is present; build steps decide what to produce.
                return
            size = path.resolve().stat().st_size
            if size > max_bytes:
                size_kib = size / 1024.0
                max_kib = max_bytes / 1024.0
                raise RuntimeError(
                    f"{label} is too large: {size} bytes ({size_kib:.1f} KiB) > "
                    f"{max_bytes} bytes ({max_kib:.1f} KiB) at {path}"
                )

        check(self.project_root / 'target' / 'femtocli.jar', self._NORMAL_JAR_MAX_BYTES, 'Normal build JAR (femtocli.jar)')
        check(self.project_root / 'target' / 'femtocli-minimal.jar', self._MINIMAL_JAR_MAX_BYTES, 'Minimal build JAR (femtocli-minimal.jar)')

    @staticmethod
    def _extract_region(content: str, region: str, *, path: Path) -> str:
        """Extract a region from the content delimited by // region name ... // endregion name.

        Args:
        - content: The full content string.
        - region: The region name to extract.

        Returns:
        - The extracted region content, or the original content if region not found.
        """
        region_re = re.compile(r'//\s*region\s+' + re.escape(region) + r'\s*([\s\S]*?)//\s*endregion\s+' + re.escape(region), re.MULTILINE)
        match = region_re.search(content)
        if match:
            return match.group(1).strip()
        return content

    def _ensure_examples_jar(self):
        """Ensure the examples fat jar exists.

        The README renderer executes examples via:
          examples/target/femtocli-examples.jar
        """
        jar = self.project_root / 'examples' / 'target' / 'femtocli-examples.jar'
        if jar.exists():
            return
        # Build the examples module jar.
        self.run_command(['mvn', '-q', 'package'], 'Building examples jar', cwd=self.project_root / 'examples')

def main():
    parser = argparse.ArgumentParser(
        description='Bump version and deploy femtocli library',
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog='''
Examples:
  # Full release (default): bump minor, test, build, deploy, commit, tag, push, GitHub release
  ./release.py

 Note: CHANGELOG.md must have content under [Unreleased] section before releasing.
        '''
    )

    parser.add_argument(
        '--major',
        action='store_true',
        help='Bump major version (x.0.0)'
    )
    parser.add_argument(
        '--minor',
        action='store_true',
        help='Bump minor version (0.x.0) [default]'
    )
    parser.add_argument(
        '--patch',
        action='store_true',
        help='Bump patch version (0.0.x)'
    )
    parser.add_argument(
        '--no-deploy',
        action='store_true',
        help='Skip deployment to Maven Central (deploy is default)'
    )
    parser.add_argument(
        '--no-github-release',
        action='store_true',
        help='Skip GitHub release creation (github-release is default)'
    )
    parser.add_argument(
        '--no-push',
        action='store_true',
        help='Skip pushing to git remote (push is default)'
    )
    parser.add_argument(
        '--skip-tests',
        action='store_true',
        help='Skip running tests'
    )
    parser.add_argument(
        '--dry-run',
        action='store_true',
        help='Show what would happen without making changes'
    )
    parser.add_argument(
        '--no-minimal',
        action='store_true',
        help='Skip building/publishing the minimal artifact (separate artifactId femtocli-minimal)'
    )
    parser.add_argument(
        '--build-minimal',
        action='store_true',
        help='Only build the minimal artifact (does not deploy)'
    )
    parser.add_argument(
        '--test-minimal',
        action='store_true',
        help='Only run tests with the minimal build settings (does not deploy)'
    )
    parser.add_argument(
        '--render-readme',
        action='store_true',
        help='Render @femtocli:* directives in README.md (in-place), then exit'
    )
    parser.add_argument(
        '--github-only',
        action='store_true',
        help='Only publish the current version to GitHub (optionally push commits/tags first)'
    )

    args = parser.parse_args()

    # Determine project root
    script_path = Path(__file__).resolve()
    project_root = script_path.parent

    bumper = VersionBumper(project_root)

    if args.render_readme:
        bumper.render_readme_directives(check=True)
        return

    # Standalone commands
    if args.build_minimal:
        bumper.build_minimal()
        return

    if args.test_minimal:
        bumper.test_minimal()
        return

    # Get current version
    current_version = bumper.get_current_version()
    print(f"Current version: {current_version}")

    if args.github_only:
        tag = f'v{current_version}'
        do_push = not args.no_push

        changelog_entry = bumper.get_version_changelog_entry(current_version)
        if not changelog_entry:
            print(f"\n❌ ERROR: CHANGELOG.md does not contain a released section for {current_version}")
            print(f"Expected a section like: ## [{current_version}] - YYYY-MM-DD")
            sys.exit(1)

        local_tags = subprocess.run(
            ['git', 'tag', '--list', tag],
            cwd=project_root,
            capture_output=True,
            text=True,
            check=True,
        )
        if tag not in {line.strip() for line in local_tags.stdout.splitlines() if line.strip()}:
            print(f"\n❌ ERROR: Local git tag {tag} does not exist")
            print(f"Create it first, e.g. git tag -a {tag} -m 'Release {current_version}'")
            sys.exit(1)

        if args.dry_run:
            print("\n=== DRY RUN MODE ===")
            print("\n📋 Actions that would be performed:")
            if do_push:
                print("  • git push")
                print("  • git push --tags")
            print(f"  • gh release create {tag} (or upload assets if the release already exists)")
            print("\n✓ No changes made (dry run)")
            return

        print("\nThis will:")
        step = 1
        if do_push:
            print(f"  {step}. Push current commits")
            step += 1
            print(f"  {step}. Push git tags")
            step += 1
        print(f"  {step}. Create or update GitHub release for {tag}")

        response = input("\nContinue? [y/N] ")
        if response.lower() not in ['y', 'yes']:
            print("Aborted.")
            sys.exit(0)

        try:
            if do_push:
                print("\n=== Git push ===")
                bumper.git_push(push_tags=True)

            print("\n=== Creating GitHub release ===")
            if not (project_root / 'target' / 'femtocli.jar').exists():
                print("⚠ target/femtocli.jar not found, GitHub release may be created without assets")
            if not bumper.create_github_release(current_version):
                print("\n❌ GitHub release was not created.")
                sys.exit(1)
        except KeyboardInterrupt:
            print("\n\n⚠️  GitHub-only release interrupted by user")
            sys.exit(1)

        print("\n" + "="*60)
        print(f"✓ Successfully published GitHub release for {current_version}")
        print("="*60)
        print("\nCompleted:")
        print(f"  ✓ Pushed to remote" if do_push else "  ⊘ Push skipped")
        print("  ✓ GitHub release created or updated")
        print(f"\n📦 GitHub Release:")
        print(f"  https://github.com/parttimenerd/femtocli/releases/tag/{tag}")
        return

    # Determine bump type
    if args.major:
        new_version = bumper.bump_major(current_version)
        bump_type = "major"
    elif args.patch:
        new_version = bumper.bump_patch(current_version)
        bump_type = "patch"
    else:
        new_version = bumper.bump_minor(current_version)
        bump_type = "minor"

    print(f"New version ({bump_type}): {new_version}")

    # Set defaults (deploy and github-release are ON by default)
    do_deploy = not args.no_deploy
    do_github_release = not args.no_github_release
    do_push = not args.no_push
    do_minimal = not args.no_minimal

    # Validate changelog before proceeding (unless dry-run)
    if not args.dry_run:
        if not bumper.validate_changelog(new_version):
            sys.exit(1)

    if args.dry_run:
        print("\n=== DRY RUN MODE ===")

        # Show file diffs
        bumper.show_version_diff(current_version, new_version)
        bumper.show_changelog_diff(new_version)

        # Show actions that would be taken
        print("\n📋 Actions that would be performed:")
        if not args.skip_tests:
            print("  • mvn clean test")
        print("  • mvn clean package")

        if do_deploy:
            # In deploy mode we do TWO deploys when minimal is enabled.
            print("  • mvn clean deploy -P release")
            if do_minimal:
                print("  • (temp copy) mvn clean deploy -P release,minimal")
        else:
            if do_minimal:
                print("  • (temp copy) mvn clean package -P minimal")

        print(f"  • git add pom.xml README.md CHANGELOG.md")
        print(f"  • git commit -m 'Bump version to {new_version}'")
        print(f"  • git tag -a v{new_version} -m 'Release {new_version}'")
        if do_push:
            print("  • git push")
            print("  • git push --tags")
        if do_github_release:
            print(f"  • gh release create v{new_version} (with CHANGELOG entry + femtocli.jar)")

        print("\n✓ No changes made (dry run)")
        return

    # Confirm
    step = 1
    print("\nThis will:")
    print(f"  {step}. Update version: {current_version} -> {new_version}")
    step += 1
    print(f"  {step}. Update CHANGELOG.md")
    step += 1

    if not args.skip_tests:
        print(f"  {step}. Run tests")
        step += 1

    print(f"  {step}. Build package")
    step += 1

    if do_minimal and not do_deploy:
        print(f"  {step}. Build minimal artifact")
        step += 1

    if do_deploy:
        print(f"  {step}. Deploy to Maven Central")
        step += 1

    print(f"  {step}. Commit and tag")
    step += 1

    if do_push:
        print(f"  {step}. Push to remote")
        step += 1

    if do_github_release:
        print(f"  {step}. Create GitHub release")
        step += 1

    response = input("\nContinue? [y/N] ")
    if response.lower() not in ['y', 'yes']:
        print("Aborted.")
        sys.exit(0)

    try:
        # Create backups before making any changes
        print("\n=== Creating backups ===")
        bumper.create_backups()

        # Update version files
        print("\n=== Updating version files ===")
        bumper.update_pom_xml(current_version, new_version)
        bumper.update_readme(current_version, new_version)
        bumper.update_examples_pom_xml(current_version, new_version)
        bumper.update_changelog(new_version)

        # Run tests
        if not args.skip_tests:
            print("\n=== Running tests ===")
            bumper.run_tests()
            # Also run minimal tests by default when releasing minimal
            if do_minimal:
                print("\n=== Running minimal tests ===")
                bumper.test_minimal()
        else:
            print("\n⚠ Skipping tests")

        # Build package
        print("\n=== Building package ===")
        bumper.build_package()

        # Ensure minimal artifact is built for GitHub release assets
        if do_minimal:
            print("\n=== Building minimal artifact ===")
            bumper.build_minimal()

        # Deploy
        if do_deploy:
            print("\n=== Deploying to Maven Central ===")
            print("⚠ Make sure you have configured:")
            print("  - GPG key for signing")
            print("  - Maven settings.xml with OSSRH credentials")
            response = input("\nReady to deploy? [y/N] ")
            if response.lower() not in ['y', 'yes']:
                print("Skipping deployment.")
                do_deploy = False
            else:
                bumper.deploy_release(include_minimal=do_minimal)

        # Git operations
        print("\n=== Git operations ===")
        bumper.git_commit(new_version)
        bumper.git_tag(new_version)

        if do_push:
            bumper.git_push(push_tags=True)

        # GitHub release
        if do_github_release:
            print("\n=== Creating GitHub release ===")
            # Ensure the jar exists in target/ before creating the GitHub release.
            if not (project_root / 'target' / 'femtocli.jar').exists():
                print("⚠ target/femtocli.jar not found, build artifacts may be missing")
            if not bumper.create_github_release(new_version):
                raise RuntimeError("GitHub release creation failed")

        # Cleanup backups after successful release
        bumper.cleanup_backups()

    except KeyboardInterrupt:
        print("\n\n⚠️  Release interrupted by user")
        bumper.restore_backups()
        sys.exit(1)
    except Exception as e:
        print(f"\n\n❌ Unexpected error: {e}")
        bumper.restore_backups()
        raise

    # Summary
    print("\n" + "="*60)
    print(f"✓ Successfully released version {new_version}")
    print("="*60)

    print("\nCompleted:")
    print(f"  ✓ Version bumped: {current_version} -> {new_version}")
    print(f"  ✓ CHANGELOG.md updated")
    print(f"  ✓ Tests passed" if not args.skip_tests else "  ⊘ Tests skipped")
    print(f"  ✓ Package built")
    print(f"  ✓ Minimal artifact built" if do_minimal else "  ⊘ Minimal artifact skipped")
    print(f"  ✓ Deployed to Maven Central" if do_deploy else "  ⊘ Deployment skipped")
    print(f"  ✓ Git commit and tag created")
    print(f"  ✓ Pushed to remote" if do_push else "  ⊘ Push skipped")
    print(f"  ✓ GitHub release created" if do_github_release else "  ⊘ GitHub release skipped")

    print(f"\nArtifacts:")
    print(f"  • target/femtocli.jar")
    print(f"  • target/femtocli-{new_version}.jar")
    print(f"  • target/femtocli-{new_version}-sources.jar")
    print(f"  • target/femtocli-{new_version}-javadoc.jar")
    if do_minimal:
        print(f"  • target/femtocli-minimal.jar")

    if do_github_release:
        print(f"\n📦 GitHub Release:")
        print(f"  https://github.com/parttimenerd/femtocli/releases/tag/v{new_version}")

    if do_deploy:
        print(f"\n📦 Maven Central:")
        print(f"  https://central.sonatype.com/artifact/me.bechberger.util/femtocli/{new_version}")

if __name__ == "__main__":
    main()