# Predictive alarms

The phone has an **Alarms** tab. The watch opens alarm setup from **Alarms** on
its main screen, with a round-screen layout and rotary scrolling.

Complete enabled rules now evaluate the selected model automatically on both devices.
There are no new default glucose thresholds: missing values leave a rule inactive.
Existing glucose warnings remain independently available under **Current glucose warnings**,
including when predictive alarms are off or no prediction model is selected.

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
the old rate can be expressed as an amount over that period. Rapid-change interpolation only
crosses ordinary sample intervals; gaps are not filled and forecasts are not extrapolated.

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
  "until acknowledged"; and a snooze duration. These control delivery, not CGM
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

## Automatic delivery and diagnostics

Choices remain local in `predictive-alarm-draft`, separately on phone and watch. Independent
styles use `pattern.<key>.` prefixes. Complete enabled rules use only fresh glucose and the
selected model's available forecast. No missing imported model is replaced with Linear trend
for predictive alarms. Demo data and historical file imports cannot trigger live alarms.
The phone-link protocol has not changed; phone and watch must each have their rules configured.

A match warns immediately, before the predicted event. Low/fall rules take priority over
high/rise when several match. By default an episode alerts once, until the condition clears.
Saved reminder intervals/limits, acknowledgement and snooze apply to that episode. Changing
the source resets its state. Notifications are local to each device, preventing automatic OS
mirroring from duplicating the independently evaluated watch alarm.

The phone uses its inexact five-minute alarm and network job; new Dexcom notifications and
foreground refreshes also evaluate rules. The watch uses its existing refresh schedule.
These are supplementary alerts: Android scheduling, battery restrictions, missing data and
model availability can delay or prevent delivery.

When permitted, a foreground audio service applies the chosen burst length, volume, fade,
cadence and vibration. If Android restricts background service startup, the app posts through
the pattern's Android notification channel instead. Built-in channel audio is generated from
source. Channel policy and Do Not Disturb apply; platform fallback does not guarantee custom
motor intensity or extended looping. Favorite/system tones use platform volume in fallback;
their per-burst fade and relative volume require foreground playback. User channel mute, sound and importance choices are
preserved when an app style changes. See Android's [foreground service startup restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)
and [notification channel controls](https://developer.android.com/develop/ui/views/notifications/channels).

The Alarms page reports readiness and the latest evaluation result. Phone **About →
Troubleshooting** also shows notification access, alarm volume, Do Not Disturb, glucose age
and the latest suppression/delivery reason, with links to system settings and sound preview.
Physical loudness, vibration strength and manufacturer battery policies require testing on
the actual phone and watch.
