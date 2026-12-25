# Halo Pilot

Say what you want, and Claude does it on your Android phone. For personal use.

- `app/`: the Android app. It reads the screen, taps and types, and decides what needs your yes (`Rules.java`).
- `app/src/main/assets/helper.py`: runs in Termux and passes each step to your own Claude Code in Ubuntu.
- `app/src/main/assets/pilot.txt`: what Claude is told.
- `test/`: safety rules, helper and full tasks on an emulator, with a pretend chat app and bank.

Every push builds and tests the app. The APK and pictures are on the `builds-run` branch.

The way it presses and types follows [Joyride](https://github.com/fundotinc/joyride) (MIT, `LICENSE-joyride`). The font is Inter (`LICENSE-inter-font`).
