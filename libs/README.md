# Pinned dependencies

## android-accessible-terminal 0.3.2

`android-accessible-terminal-0.3.2.aar` is the published artifact for
`io.github.mbanucu:android-accessible-terminal:0.3.2` (GPL-3.0-or-later), from
Maven Central:

<https://repo1.maven.org/maven2/io/github/mbanucu/android-accessible-terminal/0.3.2/android-accessible-terminal-0.3.2.aar>

The app links the AAR's `classes.jar`. `build.sh` verifies both hashes, then
extracts `classes.jar` with the JDK's `jar` before `javac` and `d8`. The AAR is
checked in because the Nix build has no network; the AAR's sources are not
copied or modified.

```
SHA-256 (AAR):         9d2026ad377d2557c49a255eeb2b5e52c4e252b8de752d04c32d6f5a2b112e68
SHA-256 (classes.jar): 80fcdf1affc1338197845b466cd8a8e1b353f7da10fab11173407e169912c5ae
```

The upstream release notes and API are at
<https://github.com/MBanucu/android-accessible-terminal/releases/tag/0.3.2>.
