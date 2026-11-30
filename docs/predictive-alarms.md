# Predictive alarms layout

The phone has an **Alarms** tab. The watch opens alarm setup from **Alarms** on
its main screen, with a round-screen layout and rotary scrolling.

This is the configuration stage. **New predictive alarm delivery is not active yet.**
The screen states this explicitly. Existing glucose warnings and their settings remain
available under **Current glucose warnings**; their behavior has not changed.

The layout includes:

- The selected forecast model, with a shortcut to Model on the phone or Settings on the watch.
  There is no separate alarm model. The phone names the chosen import, and a watch using
  the phone forecast names that model when its forecast is available.
- A master switch, initially on when a model is selected and off when no forecast model
  is selected (including Show forecast being off on the watch). Explicitly turning it off
  persists across model changes. Removing a model does not erase the settings.
- Independent sound and vibration switches for this device, initially on.
- Selectable predicted-low, predicted-high and rapid-fall patterns.
- Editable thresholds, a fall rate and look-ahead time. These start as **Not set**:
  no new glucose trigger values have been chosen. Glucose values follow the
  app's unit and are stored in mg/dL so changing units preserves their meaning.

## Sound, vibration and recurrence

**Sound, vibration & repeats** on the phone and **Customize alarms** on the watch open
delivery settings. The existing Sound/Vibration switches on the Alarms page stay in sync
with this editor. Editing delivery is possible before choosing a prediction model.

The phone provides:

- Simple beep, double beep, soft chime, Android's alarm-tone picker, or a favorite audio file.
  The three built-in sounds are synthesized from source; no sound binary is committed.
- Per-alarm volume (1–100% of device alarm volume), gradual increase over 5–30 seconds,
  beep repetition (including custom intervals), tune looping and 5–120-second sound bursts.
- Single, double, triple and long vibration patterns; intensity where the motor supports it;
  and independent vibration repetition, once or every 1–300 seconds.
- A later reminder interval, once or every 1–1440 minutes; a cap on extra reminders or
  "until acknowledged"; and a snooze duration. These describe future delivery, not CGM
  polling frequency or forecast look-ahead. The initial choice is no extra reminders.

The watch keeps sound on/off, built-in sounds or the device's default alarm tone, three
volume levels, vibration on/off, three patterns, supported intensity, repeat presets and
basic snooze choices. Custom files, the Android tone library, fade-in, custom intervals
and reminder limits are phone controls.

Favorite audio is selected through Android's `ACTION_OPEN_DOCUMENT` picker, with a
persisted read grant for that file only. There is no broad media/storage permission or
audio URL input. The file remains with its provider; replacing/forgetting it releases the
old grant. If it is moved, removed or access is revoked, preview reports an error and the
user chooses it again. Forgetting a favorite does not delete the original file.

**Preview for 5 seconds** is functional and explicitly initiated. It applies sound style,
relative volume, fade-in, looping/beep cadence and vibration pattern/cadence. Preview
stops automatically after five seconds, on Stop, when leaving the screen and on audio
focus loss. It never schedules future reminders. Device alarm volume and sound policies
still apply. A motor without amplitude control keeps its device intensity; the intensity
selector is disabled and explains this. Emulator tests do not establish physical loudness
or haptic strength on a real phone or watch.

Android references: [tone picker](https://developer.android.com/reference/android/media/RingtoneManager),
[document access](https://developer.android.com/training/data-storage/shared/documents-files),
[vibrator capabilities](https://developer.android.com/reference/android/os/Vibrator).

Draft choices are saved locally in `predictive-alarm-draft`, separately on phone and watch.
They do not enable or alter existing live warning preferences or schedule background work.
The next stage requires the user's thresholds and exact pattern definitions, then forecast
evaluation and sound/vibration delivery using the selected model. The phone-link protocol
has not changed.
