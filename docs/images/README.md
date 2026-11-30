# Images

The pictures the README shows, where they came from and how to make them again.
House rules: [MBanucu/phone-link-proxy#141](https://github.com/MBanucu/phone-link-proxy/issues/141).

| file | alt text | provenance |
|---|---|---|
| `verdict.png` | The probe app's own log on the phone: removeGroup success, sta after ssid= client=true, then RESULT self in peer list false (0 peers), RESULT connect to self failed ERROR, RESULT createGroup success, RESULT connect to own group failed ERROR, RESULT sta client link kept through the group true (client true/true/true; ssid //), and VERDICT self P2P is not possible: the phone cannot discover or connect to itself | screenstream 0.5.1, frame 5.982 s of run `p2p-run`, 2026-11-30, Blackview XPLORE 2 (Android 15, DokeOS 4.2). The app was started normally, so it used the framework's masked address `02:00:00:00:00:00`; the run had the hotspot off and the phone on the laptop AP. Two crops of that one frame (the app bar; the last log block) joined with an 8 px gap; the log's middle, the status bar, the group passphrase line, the floating button and the soft keyboard are outside the crops. 720x474, 97 KB. |
| `topologies.png` | Three topologies and what the probe measured on each: self-P2P lists 0 peers and cannot connect; a group owner coexists with a client STA link kept true/true/true; a group owner and the hotspot are mutually exclusive, createGroup failing BUSY | Source-controlled diagram, `topologies.svg`, rendered at 720x560 and committed as PNG. Every label is an observed value from `docs/findings.md` runs 3–5, not an expectation; the phone, chips and arrows are drawn, the text is the measurement. Not a screen capture. 720x560, 108 KB. |

## How the hero was made

The artifact is the app's own result screen, not a terminal and not a mock. On
the phone:

```console
$ capture start --dir run --ui    # screenstream 0.5.1
$ capture event p2p:verdict
$ capture stop --dir run
$ capture frames --dir run --event p2p:verdict --out frames
```

The frame is the app after one complete probe: discovery, `connect(self)`,
`createGroup()`, `connect(own group)`, `removeGroup()` and the verdict, read
back from the phone's own log. The title bar and the result block are two crops
of that frame with the middle of the log removed.

## Why the hotspot question is in the diagram

The app answers the first two questions in one run. The third, a P2P group
owner together with the hotspot, cannot be in the same screen: the two states
are mutually exclusive, and with the hotspot up every P2P call returns `BUSY`
(`docs/hotspot.md`, run 5). The diagram carries that measured result; the hero
stays one run of the app as it printed it.
