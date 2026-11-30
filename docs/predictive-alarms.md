# Predictive alarms layout

The phone has an **Alarms** tab. The watch opens alarm setup from **Alarms** on
its main screen, with a round-screen layout and rotary scrolling.

This is the configuration stage. **New predictive alarm delivery is not active yet.**
The screen states this explicitly. Existing glucose warnings and their settings remain
available under **Current glucose warnings**; their behavior has not changed.
They are also reachable from the phone's More menu and watch Settings, including when
predictive setup is off or no prediction model is selected.

The layout includes:

- The selected forecast model as read-only text. Change it on Model (phone) or in watch Settings,
  not on the alarm page. The phone names the chosen import, and a watch using
  the phone forecast names that model when its forecast is available.
- A master switch, initially on when a model is selected and off when no forecast model
  is selected (including Show forecast being off on the watch). Explicitly turning it off
  persists across model changes. Removing a model does not erase the settings. A large ON/OFF
  control leads the page; when off, all configuration below it is hidden.
- Independent sound and vibration switches for this device, initially on.
- Selectable predicted-low, predicted-high, rapid-fall and rapid-rise patterns. Rapid rise is
  initially off; existing pattern choices are preserved.
- Editable thresholds, change amounts, time spans and forecast windows. These start as **Not set**:
  no new glucose trigger values have been chosen. Glucose values follow the
  app's unit and are stored in mg/dL so changing units preserves their meaning.

## Readable, foldable setup

The overview uses distinct page titles, bold section headings, normal body copy and smaller
secondary explanations. Sections start collapsed, with a short summary; opening a top-level
section closes the previous one. Turning off a pattern hides its detailed inputs. Each pattern's
secondary **Alert style** section is also foldable.

Low/high conditions mean: any available model prediction crosses the chosen glucose threshold
within the chosen forecast window, counted from the latest glucose reading. The first crossing
is the predicted event time; the proposed warning is immediate when a fresh forecast first
shows that crossing, ahead of the event. Each pattern can have its own window. Existing `lookAhead` values
remain a fallback until the user edits a pattern's window; clearing a window explicitly leaves
it unset.

Rapid changes use a composer: **change by at least X**, **over N minutes**, **within the next H
minutes**. N measures the change interval; H is how far ahead to search. N must fit inside H.
Fall and rise have independent values and can optionally limit the starting glucose (at/below
for a fall, at/above for a rise). Existing `fallRate` is retained: once a period is chosen,
the old rate can be expressed as an amount over that period. These are saved rule descriptions,
not an active prediction evaluator.

## Default and individual alert styles

**Default alert style** supplies sound/vibration choices to all patterns initially. Inside
one pattern, turn off **Use default alert style** to give it a different tune, beep tempo,
vibration or recurrence. The first override starts as a copy of the current defaults.
Subsequent default changes update inheriting patterns, while independent styles stay separate.
Switching back to defaults retains the last own style for later reuse.

Style editors show the pattern name (for example **Low alert style**). Sound, Vibration, and
Reminders & snooze are accordions; extra sound options are folded separately. Sound off hides
sound options, vibration off hides its options, tunes hide beep tempo, beeps hide tune controls,
and reminder limits appear only when reminders are enabled. Hardware-unavailable controls are
disabled and explained. The stop-preview button appears only while a preview is running.

## Sound, vibration and recurrence

**Customize default style** or a pattern's own **Customize … style** opens delivery settings.
The Sound/Vibration switches in the overview stay in sync
with this editor. Select a model and turn predictive setup on to reveal these controls.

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
old grant only when no other saved style references that URI. If it is moved, removed or access is revoked, preview reports an error and the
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
Existing device-default keys are unchanged; independent styles use `pattern.<key>.` prefixes.
They do not enable or alter existing live warning preferences or schedule background work.
The next stage requires the user's thresholds and exact pattern definitions, then forecast
evaluation and sound/vibration delivery using the selected model. The phone-link protocol
has not changed.
