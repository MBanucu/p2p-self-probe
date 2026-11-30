# Pinned dependencies

## android-accessible-terminal 0.3.0

`android-accessible-terminal-0.3.0.aar` is the published artifact for
`io.github.mbanucu:android-accessible-terminal:0.3.0` (GPL-3.0-or-later), from
Maven Central:

<https://repo1.maven.org/maven2/io/github/mbanucu/android-accessible-terminal/0.3.0/android-accessible-terminal-0.3.0.aar>

The app links the AAR's `classes.jar`. `build.sh` verifies both hashes, then
extracts `classes.jar` with the JDK's `jar` before `javac` and `d8`. The AAR is
checked in because the Nix build has no network; the AAR's sources are not
copied or modified.

```
SHA-256 (AAR):         8ae54590a8b2ad6b45ec1fcfd124d6915e72215762380a745c6627806455621a
SHA-256 (classes.jar): 1d02372396f15cb0b2d28b38710436a4968620aee0d71d7d572b4feb66878011
```

The upstream release notes and API are at
<https://github.com/MBanucu/android-accessible-terminal/releases/tag/0.3.0>.
