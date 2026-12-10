# How a glucose watch app became a place for citizen science on yourself

## September: a number on the wrist

GlucoWatch began on 22 September 2026 with one wish: to see the glucose reading from a Dexcom sensor on a
Wear OS watch without pulling out the phone. Within a day it read Dexcom Share and drew a watch face. Within
a week it also read Nightscout, the free server many people with diabetes run for themselves, and the phone
app appeared, first as a relay that carries readings to the watch over Bluetooth. Pump data from Medtronic
CareLink followed. From the start the rule was: no project server, no Google Play Services, and a demo mode
so that anyone can try it with no sensor at all. That rule is what let F-Droid, the free-software app store,
accept the app at the end of October.

## October and November: a record worth keeping

People who wear a sensor collect a lot of data and see little of it. GlucoPhone learned to export history,
to make PDF reports of glucose and insulin by time of day, and to put workouts beside glucose: what a run
did to the curve, and how insulin acted during it. Forecasts came next, first a simple trend, then models
that run on the phone itself, and alarms that warn before a low rather than after it.

## December: from your data to questions about it

In the first ten days of December three things changed what the apps are for.

- **A store that keeps everything.** Glucose, heart rate, meals, workouts and forecasts now live in one
  store on the phone, as tracks that can be laid side by side and exported as files a researcher can open.
  Nothing in it expires: data leaves only when its owner deletes it.
- **Models anyone can plug in.** A photo of a meal can be turned into carbohydrates, fat and protein by a
  model on the phone, and any model published in the project's format can be added from a list. The
  research behind those models moved into its own repository, glucosuite-ml.
- **Trials.** A trial is a small experiment people run on themselves by the same rules: share a few hours of
  glucose or heart rate, guess the next half hour, and see who guessed better than "nothing changes". One
  person can play alone; a group can share with a server its organiser runs. The first group trial is a
  workshop in Bucharest on 12 December 2026, where twenty people guess their own glucose live.

## What it is now

GlucoWatch and GlucoPhone are still glucose tools for the watch and the phone. Around them they have become
a small platform for citizen science on yourself: you research your own health with the wearables you
already have, alone or together with others, and the data stays yours. A Garmin watch app is in the works,
and the link between any watch and the phone is written down so others can build one too.

The apps are not medical devices. They are made by Anton Kulaga and Livia Zaharia with contributors, under
the Apache-2.0 licence.
