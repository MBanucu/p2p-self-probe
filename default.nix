# The build shell and the APK derivation: a JDK, an Android SDK with build-tools
# and one platform, and zip. Kept out of flake.nix so the flake stays wiring and
# the SDK (which is large) stays in a shell of its own.
#
# The Android SDK license is per-evaluation configuration, not a package
# argument, so nixpkgs is imported again here instead of reusing
# nixpkgs.legacyPackages.
{ pkgs, nixpkgs }:
let
  androidPkgs = import nixpkgs.outPath {
    system = pkgs.stdenv.hostPlatform.system;
    config = {
      android_sdk.accept_license = true;
      # Google's SDK components are unfree under several names (cmdline-tools,
      # platform-tools, build-tools, the platform zips), so this private nixpkgs
      # instance allows unfree rather than keeping a list that changes with the
      # SDK version. Nothing from here leaks into the other shells.
      allowUnfree = true;
    };
  };
  sdk = androidPkgs.androidenv.composeAndroidPackages {
    buildToolsVersions = [ "35.0.0" ];
    platformVersions = [ "35" ];
    includeCmake = false;
    includeEmulator = false;
    includeNDK = false;
    includeSources = false;
    includeSystemImages = false;
  };
  sdkRoot = "${sdk.androidsdk}/libexec/android-sdk";
in
{
  inherit sdkRoot;

  shell = pkgs.mkShell {
    packages = [
      androidPkgs.jdk21
      androidPkgs.zip
    ];
    ANDROID_SDK_ROOT = sdkRoot;
    shellHook = ''
      export ANDROID_HOME="$ANDROID_SDK_ROOT"
      echo "android: $ANDROID_SDK_ROOT"
    '';
  };

  # Compiled by `nix flake check`, and available as packages.<system>.default.
  # The sandbox copy has no build/ directory, so build.sh generates a throwaway
  # dev key there on every build: the artifact is valid but not reproducible.
  # That is the local/test path only; this probe is not published anywhere.
  apk =
    pkgs.runCommand "p2p-self-probe-apk"
      {
        nativeBuildInputs = [
          androidPkgs.jdk21
          androidPkgs.zip
        ];
        ANDROID_SDK_ROOT = sdkRoot;
        meta = {
          license = pkgs.lib.licenses.gpl3Plus;
        };
      }
      ''
        export HOME=$TMPDIR
        cp -r ${./.} app
        chmod -R u+w app
        ./app/build.sh
        install -Dm644 app/build/p2p-self-probe.apk $out/p2p-self-probe.apk
      '';

  # ProbeLogic tests and the recorded run-3 fixture. No Android SDK needed, just
  # a JDK; that keeps this check fast even when the APK cache is cold.
  tests =
    pkgs.runCommand "p2p-self-probe-tests"
      {
        nativeBuildInputs = [ androidPkgs.jdk21 ];
      }
      ''
        export HOME=$TMPDIR
        cp -r ${./.} app
        chmod -R u+w app
        cd app
        ./tests/run-tests.sh
        touch $out
      '';
}
