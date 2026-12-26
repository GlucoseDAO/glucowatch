# Trials: guess your own data or the host's, alone or together

A trial is a game with your own readings. You look at your glucose or heart rate up to now, draw how you
think it will go on, and later see how close you were, beside a plain "no change" guess. Several people can
play the same trial and see each other's lines on a dashboard.
In a [streamed trial](#a-trial-for-people-without-a-sensor) everyone guesses the host's readings instead, so
people without a sensor can play.

Choose **Play on my own** for a local trial, **Join a trial** for an invitation you received, or
**Host a trial** to run a shared trial on your server. Only the shared routes need a trial server.

This page explains playing alone, how the shared parts connect, how to host or join, and how to run the server.
The design and its history are in [citizen-trials.md](citizen-trials.md). This is not medical advice, and a
trial does not change how the app shows or alarms on your glucose.

The animation and screenshots are from the emulator on demo data. The animation shows the shared path:
hosting, sharing an invitation, and joining with it.


<img src="images/gifs/trial.gif" width="300" alt="Animation: a host makes a trial and shares an invitation; a participant pastes it, joins and starts sharing">

## Play on my own

<img src="images/gifs/solo.gif" width="300" alt="Animation: Play on my own, the length chooser at 1 hour, Create solo trial, Start trial, the chart with the last three hours, a sideways drag back to earlier readings and back, a guess drawn across the next hour and locked">

No host, invitation or trial server is needed. This is a private game on the phone:

1. Open **Trials → Play on my own**.
2. Give it a title. Select **Use Glucose**, **Use Heart rate**, or both. Tick **Predict** for
   each track you want to guess; unticked prediction tracks still show their readings.
3. Choose **How far ahead you guess**: 15 min, 30 min, 1 h (the default), 2 h, 4 h, or another number of
   minutes. Tap **Create solo trial**, then **Start trial** when ready. Until the first readings arrive the chart
   says it is loading; if none is fresh (a disconnected sensor or watch), it says so and waits.
4. Once a fresh reading is available, draw across the right part of its chart and tap
   **Lock in my guess**. The guess covers the length you chose, a point every five minutes, for glucose
   and heart rate alike. The chart shows the last three hours; drag the past sideways to look further back.
   Each track keeps its own curve and result.
5. After that interval and the sensor-arrival allowance, the result appears beside the
   "no change" baseline. You can draw another guess after the previous one settles.
6. **Stop trial** pauses collection and drops any unfinished guess. Saved results remain
   under **My solo trials**. **Delete solo trial** removes its local session; your normal
   source history remains.

Only readings already available through your phone's configured glucose source or Health
Connect are used. Missing readings stay missing. Demo data works without a sensor, account
or network. Normal source fetching still uses the service you selected; the solo trial
does not upload readings, guesses or scores and has no sharing link or send queue.

The Trials screen refreshes a running session while open, and catches up from available
readings when reopened. Reopening does not reset a locked guess or its times. A solo trial
belongs to the data source/account it started with: switch back to continue it after a
source change, or create a new trial. Existing results stay available locally. Other shared
trials retain their own separate sharing choices.

### A trial file someone sent you

A trial is one small JSON file ([the trial file](trial-protocol.md)). Open one from a file
manager or a chat, share it to GlucoWatch, or tap **Open a trial file** on the Trials screen.
The phone shows what it asks for: the tracks you guess or share, the models your guesses are
compared with and its questions. A file that is not a trial says why.

When the file is a new version of a trial you already have (its `x-previous` names that
version), **What changed since the version you have** lists each change in plain words: a
title, a longer guess, a track, model or question added or removed. A file older than the one
you hold says so.

**Play it on my own** makes a solo trial on the file's rules. It gets an id of its own, has
no consent form and no host's stream, and sends nothing; it is never the shared trial. To take
part in the shared trial, open the invitation link or QR code from its host: a file carries no
server.

To pass a trial on, open it and use **Pass on the rules**: **Show the rules as a QR code** (another phone's camera
opens GlucoWatch at the trial file), **Send the rules to someone** (Android's share menu), **Save the rules as a
file**, or **Edit the rules as a new version**, which changes the title, the description or how far ahead you guess
and names the version it replaces. The file and the code hold the rules only, never readings, answers or results,
and they let nobody into a shared trial: that takes an invitation from its host. Above **Play it on my own** the
page says that nothing leaves the phone.

### Questions and measurements

A trial may ask questions besides your readings: once when you take part, with each guess you lock, every so
often while it runs (a fingerstick value every hour, for example), at set times of day (08:00 and 20:00), or a
while after something happens: a meal you logged, an insulin dose, the end of a workout, or a guess you locked
("2 h after each meal"). The question's card says which time or which meal it is for. A question after an event
is asked once for each event, and each one stays until you answer or skip it, or a day passes: two meals an hour
apart give two cards. A question at a time of day shows only for the latest time that passed; when the next time
comes, it takes the place of an unanswered earlier one. An answer always goes to the card you typed it on: if that
asking has passed by the time you tap **Save answers**, the app says so and saves nothing for it. Meals and doses are read
from your own data source on this phone, and workouts from the ones the app has. They show on the trial's page under the start
button. Every answer starts blank, and a measurement shows its unit beside the field. **Save answers** keeps the
ones you answered and leaves blank ones for later; **Skip this question** skips one asking, and a question about a
guess never touches the guess. In a solo trial the answers stay on the phone. In a shared trial a number or a
choice goes to the trial under your participant number; a written answer stays on the phone.

### A questionnaire

A trial file may ask only questions: no readings, no guesses and no scores (its `x-tracks` is empty or left
out). Its page shows the questions and your latest answers, and **Start the questionnaire** begins the times
and events they are asked after. Played on your own, the answers stay on the phone; in a shared one, number and
choice answers go to the trial as above. The app does not notify you: due questions wait on the page until you open it.

## What the phone keeps

From **0.1.22**, readings, locked guesses and results are archived without an age or count limit until
you explicitly delete the trial. A result with too little truth to score is kept too. Recent charts keep
26 hours of readings and the screen lists up to 200 results; those display limits do not remove the
durable archive. Available history from older versions is migrated as the trial is saved or run; data
already removed by an older version cannot be recovered.

Shared batches are archived before sending. Offline batches remain pending across restarts, and a
successful send keeps the local archive for later comparison or **Send everything again**. An upgrade
retains the old send queue until migration completes. Chart history from before Start stays private and
never enters a server retry. Solo data has no server send queue and is never uploaded by trial sharing.
Deleting a trial removes its sessions and archived copies from this phone, including earlier invitations;
it does not delete the trial's server data. Android uninstall/clear-storage also removes private app data.

## How shared trials connect

```mermaid
flowchart LR
    subgraph person["One person"]
        sensor["Glucose sensor<br/>(Dexcom, Nightscout, pump)"]
        watch["Watch<br/>heart rate"]
        phone["GlucoPhone<br/>Trials screen:<br/>what is shared, guesses, scoring"]
        sensor -->|readings| phone
        watch -->|"heart rate, by the minute<br/>(Health Connect)"| phone
    end
    host["Host's phone<br/>makes the trial<br/>and the invitations"]
    server[("Trial server<br/>Apache IoTDB")]
    board["Dashboards and analysis<br/>Grafana, Python, a notebook"]
    host -->|"the trial's rules,<br/>one login per invited person"| server
    host -.->|"one invitation link per person<br/>(chat, QR code)"| phone
    phone -->|"only between Start and Stop,<br/>only the data ticked:<br/>readings, guesses, scores"| server
    server -->|"read-only login"| board
```

| Part | What it does in a trial |
|---|---|
| **Sensor and watch** | Nothing new. The phone already reads glucose from your source and heart rate from Health Connect. |
| **GlucoPhone** | Holds every rule: what you agreed to share, when a guess may be locked, how it is scored. It sends rows to the trial server and can run a trial with no dashboard at all. |
| **Host's phone** | The same app. It stores the trial's rules on the server and makes one invitation per person. |
| **Trial server** | An [Apache IoTDB](https://iotdb.apache.org/) that someone runs. It stores what phones send and gives it back to dashboards. It decides nothing. |
| **Dashboards** | Anything that reads IoTDB with the read-only login: Grafana, a Python script, a notebook. |

The app knows no server by name: a shared trial runs on a server its host chooses, and the address travels inside
the invitation. GlucoseDAO runs one for workshops ([The GlucoseDAO trial server](#the-glucosedao-trial-server)).

### What a shared trial sends, and when

This table applies to host/join trials. Solo trials send none of these records.

| What | When | Where it goes |
|---|---|---|
| Readings of a kind of data you ticked **Share** for | Only readings taken between **Start sharing** and **Stop sharing**; the last of them may be delivered a moment after you stop | Your own branch of that trial on its server |
| The curve you drew, when you lock it | At the moment you lock it | The same branch |
| How far off the guess was, and how far off "no change" was | When the guessed time has passed | The same branch |
| Your answer to a number, scale or choice question, with the time of day or the meal, dose or workout it was asked for | When you tap **Save answers** | The same branch; a written answer never leaves the phone |
| Anything else: your history from before Start, other kinds of data, your name, your source's login | Never | Nowhere |

You appear in a trial under a made-up id such as `p3a096533`, new for every trial, so two trials cannot be
joined up to find one person. The mark your phone leaves when it takes an invitation is a different one in every
trial too, and an invitation can read only its own trial's rules, not which other trials the server holds.
Older versions of the app were looser: invitations made with them can still read the titles and rules of all trials on
their server, and a phone that joined with one left the same mark in each trial.

## Host a trial

You need a trial server and its host login (see [Run a trial server](#run-a-trial-server)).

1. Open **Trials** in the bottom bar and tap **Host a trial**.
2. Give the trial a title.
3. For each kind of data, tick **Share** if the trial asks people for it, and **Predict** if people also draw
   guesses for it.
4. Choose whose readings people guess: **Everyone guesses their own**, which is chosen already, or
   **Everyone guesses mine** ([a trial for people without a sensor](#a-trial-for-people-without-a-sensor)).
5. For a study, turn on **This is a research study**. It adds a consent form with suggested text: who is
   responsible for the data, a contact for questions, withdrawal and deletion, the purpose, how many days the
   data is kept, and optionally the legal basis and a link to your information sheet. Check the suggestions
   against what your institution asks for. See [Consent and data protection](#consent-and-data-protection).
6. Leave **Show people a leaderboard** on, or turn it off so that each person sees only their own results
   ([Without a leaderboard](#without-a-leaderboard)). The research switch does not change it.
7. Enter the server's address and the host login, and tap **Create**. The app stores the trial's rules on the
   server.
8. On the trial's page, choose how many people to invite and tap **Make invitations**. Each invitation is one
   link. Send each person their own, with **Share** or **Copy**.
9. To take part in your shared trial, tap **Take part myself**. You join through an invitation
   of your own, like everyone else. For a game with no server or other players, use
   [Play on my own](#play-on-my-own) instead.


**Who has done how much**, on the same page, has a row for each person you invited: how many guesses they locked, how
many of those have a score, how many questions they answered, and when they last sent something. **Refresh** reads it
again. A person who withdrew their consent is marked "withdrew".

**Export the results** makes one file of everyone's readings, guesses, scores, answers and consent, as **CSV** for a
spreadsheet or **Parquet** for Python, R and other analysis tools. Both hold the same rows and columns; people are
numbers, never names. The phone then asks where to save the file or whom to send it to. Written notes are not in it:
they never leave the participants' phones. A person who withdrew stays in the file, marked "withdrawn" in the
`consent` column, until their data is deleted on the server.

An invitation lets its holder into this one trial, and they can write only their own readings there. The
people you invite never see the server's address or any login.

## Take part in a trial

You need nothing but the invitation link the host sent you.

1. Open the invitation link on your phone (tap it in a chat, or scan its QR code), or open **Trials**, tap **Join a
   trial** and paste it.
2. The app shows what the trial asks for. Untick anything you do not want to share. **Predict** can only be
   ticked for data you share. Right above **Join**, **What Join sends** lists what goes to which server as the
   boxes stand now, and what stays on the phone (written answers always do).
3. Tap **Join**, and **Start** when you are ready.


4. For each kind of data with guesses, drag a finger across the right part of the chart to draw how you think
   the line will go on, then tap **Lock in my guess**. A guess can be locked only while your data is fresh, so
   it is always about the future.

<img src="images/trials/guess-locked.png" width="300" alt="A running trial: your own chart, and a locked guess ahead of "now"">

5. When the guessed time has passed, the result appears: how far off you were on average, and how far off "no
   change" was.
6. **Stop sharing** ends the sharing. **Leave this trial** forgets it on your phone. Opening an invitation to
   a trial you left says so at the first **Join**, before anything is sent; a second **Join** takes part again
   from that moment, and nothing kept from your earlier time is sent.

A trial goes on with the screen closed. Under **With the screen closed** on its page, choose how often: every 30 s or
1 min (a notification stays and it uses more battery; Android 15 allows this about 6 hours a day, then the 5-minute
rounds carry on), every **5 min** (recommended: a CGM reads every 5 minutes), 15 min or 1 h, or only while the
Trials screen is open. Nothing is lost between sends: each one carries everything new since the last, and a guess
whose time has passed is scored in the background. Android may stretch the intervals in deep sleep. Heart rate read
with the screen closed needs Health Connect's background permission, which the app asks for when you choose an interval.

A trial you give only heart rate to needs no glucose source: Health Connect or the paired watch is enough, and the app
asks for Health Connect's heart rate permission when you start. It goes on when you connect or change a glucose source.
Demo data pauses it, because its heart rate is made up too.

A shared trial you give glucose to keeps to the data source it started sharing from. Switch to another account (or to demo data, which is
never shared) and the trial pauses until you switch back, or stop and start it again to share the new source. In a
trial where everyone guesses the host's readings, a guess is scored once the host's readings reach its end; if the
host's phone is offline, the guess waits up to two hours past its time and is then scored on what came.

## A trial for people without a sensor

In a streamed trial everyone guesses the **host's** readings. Only the host needs a sensor (or demo data); the
participants need nothing but the app and their invitation. This suits a workshop or a class.

<img src="images/gifs/streamed-trial.gif" width="300" alt="Animation, each frame labelled with its phone: the host streams; participant 1 opens the invitation, sees the host's last 3 hours and locks a guess; participants 2 and 3 lock theirs; 20 minutes later each is scored against the host's readings and against no change"> <img src="images/trials/streamed-guest.png" width="300" alt="A participant's phone in a streamed trial: the host's glucose up to now and a locked guess ahead of it">

**The host:**

1. Open **Trials**, tap **Host a trial**, give it a title and tick what everyone guesses (glucose, heart rate or
   both).
2. Under **Whose readings do people guess?**, choose **Everyone guesses mine**.
3. Enter the server's address, the host login and its password, and tap **Create**.
4. On the trial's page, make the invitations (one per participant) and send each person their own.
5. Tap **Stream my readings**. Your phone sends the last three hours of the ticked data at once, so the
   participants have a line to guess from, then each new reading as it comes.
6. Choose how often to stream with the screen closed (every 5 minutes is the default; see
   [Take part in a trial](#take-part-in-a-trial)). **Stop streaming** pauses it.

**A participant:**

1. Open the invitation link on the phone (or paste it under **Trials → Join a trial**). The app says that
   everyone guesses the host's readings.
2. Tap **Join**, then **Start playing**.
3. The chart shows the host's readings. Draw your guess across the right part and tap **Lock in my guess**.
4. When the guessed time has passed, the result comes: how far off you were, and how far off "no change" was.
5. Further down, the **Leaderboard** ranks everyone in the trial by how close their guesses came.

What a streamed trial sends:

| Who | What | Where |
|---|---|---|
| The host | Readings of the ticked data: the three hours before **Stream my readings**, then while streaming | The host's branch of the trial (`phost`) |
| A participant | The curves they draw and their scores. None of the participant's own readings, whatever their phone holds | Their own branch, under a made-up id |

Everyone with an invitation can read the host's readings in the app: that is what the host agrees to by choosing
**Everyone guesses mine**. The host's doses and meals are not shown to participants.

A participant's phone reads the host's readings from the trial server every 20 seconds. A guess can be locked
only when the host's newest reading is fresh (at most 10 minutes old for glucose), so a guess is always about the
future.

## The GlucoseDAO trial server

GlucoseDAO runs a trial server for workshops and classes:

| What | Address |
|---|---|
| IoTDB (the trial server; the app's server address) | `https://iotdb.glucosedao.org` |
| Grafana (the trial dashboards; pick a trial from the list) | `https://grafana.glucosedao.org` |

Its logins (`host` to make trials and invitations, `student` to read dashboards) are given personally by the
organisers, never in this repository, a chat or a screenshot. Participants need no login: their invitation
carries their own.

Its operators answer server and dashboard questions in the project's chat. Anyone can still run their own server
([Run a trial server](#run-a-trial-server)); the app knows no server by name.

## Consent and data protection

A host may add a consent form to any shared trial, streamed or not. It is part of the trial file, so it cannot
be changed after people joined: a changed form is a new trial.

- **Joining.** The participant's join page shows the form (who is responsible, the purpose, how long the data is
  kept, the legal basis, the contact, the information link) and a box, "I have read this and agree to take
  part". **Join** works only once it is ticked.
- **The record.** Before anything else is sent, the phone writes the agreement to the trial server:
  `consent.given = 1` in the participant's branch, at the time of joining. The trial's id is the hash of its
  file, form included, so the record says which text was agreed to. If the server cannot take the record, the
  person has not joined.
- **Withdrawing.** **Withdraw consent** on the trial's page stops sharing at once, records `consent.given = 0`,
  shows the contact to ask for deletion (with the participant's made-up id), and removes the trial from the
  phone.
- **Deleting.** What was already sent stays until the people running the server delete it: a participant's
  login may write only its own branch and cannot delete. The host answers deletion requests.

The app produces the form and the records. Whether the form is enough for an institution, and keeping its
promises (the purpose, the retention, deletion), stays with the host. A trial without a form works as before.

## The leaderboard

<img src="images/trials/leaderboard.png" width="300" alt="The leaderboard of a streamed trial on the GlucoseDAO server: three made-up participants ranked for glucose and for heart rate, each with their average distance, no change's, a check when they beat it, and the points scored">

Every shared trial's page has a **Leaderboard**, unless its host turned it off, for the host and every participant, laid out as on sugar-sugar:

- **Your place:** your rank of everyone ranked ("#2 of 14"), the top percentage, your average error, and whether you
  beat "no change". Before your first guess is scored it says how to get ranked.
- **One table per guessed track** (Glucose / Heart rate tabs): rank, with 🥇🥈🥉 for the top three; the player ("You",
  or "Player N" by rank: nobody's made-up id is shown); how many points were scored; the average distance of their
  guesses from what really happened (lower is better), with ✓ when they beat "no change".

The host's stream in a streamed trial is not a player. The board reads itself again while the page is open, at most once
a minute, and **Refresh leaderboard** reads it at once. It reads only what every invitation may already read;
organisers have the same table in the terminal (`scripts/trial_iotdb.py board`) and on the dashboard.

### Without a leaderboard

A host can turn the leaderboard off when making the trial. A participant's page then shows **Your results**, their own
average for each kind of data, and no other person's. The host still sees everyone's. The choice is part of the trial
file, so it is the same for everyone and cannot change while the trial runs, and the join page says it.

The server keeps the same rule: with the leaderboard off, an invitation may read only that person's own data, and the
host's readings when everyone guesses those. Two logins still read every trial, `student` and `phone`: do not give them to
participants of such a trial.

## How a guess is judged

- **The curve.** Your drawing snaps to a grid of a point every 5 minutes over the trial's length (1 hour unless
  the host or you chose another), for glucose and heart rate alike.
- **The truth.** For glucose, the reading nearest each point. Heart rate jumps around, so each point is
  compared with the average of the readings in a five-minute window around it.
- **The score.** The average gap between your curve and the truth.
- **The opponent.** "No change", a flat line at the last value you saw. Beating it is harder than it sounds.
- **Missing readings.** A curve with truth for fewer than half its points is not scored. A lost connection
  never becomes a good or a bad score.

The trial's host can set other lengths and steps; the rules of a trial are fixed when it is made.

## Several trials at once

You can host trials and take part in trials, several at a time. The Trials screen lists them as **Trials I
host** and **Trials I take part in**.


What keeps them apart:

| Case | What happens |
|---|---|
| Two running trials both ask for your glucose | One reading goes to each of them, and to no trial you did not tick glucose for. |
| A guess | It belongs to one trial. You can have one open guess per kind of data in each trial. |
| One invitation opened on two phones | The first phone takes it. The second is told it is in use and to ask the host for another. |
| Two trials with the same title and rules | They stay two trials: each gets a random part in its id when it is made. |
| Two hosts on one server | Each trial is its own branch. A participant's login reaches only their own place in one trial. |
| You host a trial and play in it | You take part through an invitation you make for yourself. |
| A streamed trial | Only the host's readings are shared; each participant sends only their own guesses and scores. |

## Run a trial server

The server is an Apache IoTDB. The repository has a tool that fetches the official release, checks it and
sets it up; nothing of IoTDB is kept in the repository. IoTDB 2.0 needs Java 17 or newer; the JDK 21 that builds
the app will do (Temurin 21 from adoptium.net, `brew install --cask temurin@21`, or
`winget install EclipseAdoptium.Temurin.21.JDK`).

```bash
uv run scripts/trial_iotdb.py start        # download once, turn on REST and MQTT, start
uv run scripts/trial_iotdb.py setup        # the trial layout and three logins; prints their passwords
```

**A server set up before 25 December 2026 needs `setup` once more.** Until then it refused to record a participant's
agreement, so nobody could join a trial with a consent form, and it may refuse answers to questions asked at a time of
day or after a meal, dose or workout (those wait on the phone, and are sent once the server takes them). Give your current passwords again
(`--host-password`, `--phone-password`, `--student-password`): without them `setup` makes new ones. Trials,
invitations and results stay as they are.

`setup` makes three logins:

| Login | For | May do |
|---|---|---|
| `host` | People who make trials | Store trials and make invitations. It can also change other logins: give it only to people who may administer this server. |
| `student` | Dashboards and analysis | Read every trial. It is refused when it writes. |
| `phone` | A group link shared by everyone, when per-person invitations are not wanted | Write into any trial. |

Phones need **https** with a certificate they trust: a release build of the app refuses plain http, even on
your own Wi-Fi (debug builds and the emulator's `http://10.0.2.2:18080` are the exception). To expose a server:

1. Give it a name in DNS and open ports 80 and 443 to it.
2. Put a reverse proxy in front of IoTDB's REST port; [Caddy](https://caddyserver.com/docs/quick-starts/reverse-proxy)
   gets the certificate by itself: `caddy reverse-proxy --from trials.example.org --to 127.0.0.1:18080`.
3. Keep IoTDB's own ports (REST, MQTT, RPC) closed to the outside; only the proxy reaches them.
4. Change the `root` password before the server is reachable, and keep it out of the app.
5. Make invitations with the https address; it travels inside each invitation.

For a one-day workshop where the venue's Wi-Fi gets in the way, use a server that already has https (such as
[the GlucoseDAO one](#the-glucosedao-trial-server)) rather than a laptop in the room, and test one invitation on
a real phone before the session.

More commands for organisers and developers:

```bash
uv run scripts/trial_iotdb.py invite TRIAL --count 5 --password HOST   # invitations without the app
uv run scripts/trial_iotdb.py demo TRIAL --people 6 --phone-password P --student-password S   # made-up participants
uv run scripts/trial_iotdb.py board TRIAL --password S                 # a leaderboard in the terminal
uv run scripts/trial_iotdb.py stop
```

### Simulate a trial

To try a trial, rehearse a workshop or test a change, without real participants. Three levels, each needing
the one before it only where said:

1. **A server with made-up people** (no phone, no emulator). Start a local server as above, store a trial and let
   made-up participants play it, with an hour of history and then live readings, guesses and scores:

   ```bash
   uv run scripts/trial_iotdb.py start && uv run scripts/trial_iotdb.py setup --phone-password P --student-password S --host-password H
   echo '{"title": "Rehearsal", "x-tracks": [{"track": "glucose", "horizon_s": 900}, {"track": "heart_rate"}]}' > trial.json
   uv run scripts/trial_iotdb.py trial trial.json --user phone --password P
   uv run scripts/trial_iotdb.py demo TRIAL --people 6 --phone-password P --student-password S
   uv run scripts/trial_iotdb.py board TRIAL --password S  # the leaderboard
   ```

   `--replay recorded.csv` adds a recorded person (a CSV with a time column and one column per track) beside the
   made-up ones. The trial file's format is in the docstring of `scripts/trial_rules.py`. Point Grafana at the server ([Dashboards](#dashboards)) to watch it.

2. **One phone in the trial** (the Android emulator; create the AVD first, see
   [development.md](development.md#4-create-the-virtual-devices)). `scripts/trial_screenshots.py` stores a trial
   on the local server, opens it in GlucoPhone with demo data, joins, starts sharing, locks a guess and captures
   each screen; `--results-after 20` waits until the guess is scored.

3. **A streamed trial with several phones**: one host phone streaming made-up glucose and heart rate, up to three
   participant phones with no glucose source guessing it, checked on the server at the end:

   ```bash
   uv run scripts/trial_stream_check.py --host-password-file FILE --guests 3          # the local server
   uv run scripts/trial_stream_check.py --host-password-file FILE --guests 3 \
       --url https://iotdb.example.org --app-url https://iotdb.example.org            # a real one
   ```

   The host login's password is read from FILE, never typed on the command line, and no screenshot shows it or an
   invitation link. `--consent` adds a test consent form and checks that every participant's agreement reached the
   server. Each emulator wants about 2 CPU cores and 2 GB of memory. On a machine that reaches the internet through
   a proxy, the phones get it as their own setting (the script reads `https_proxy`).

A simulated trial on a shared server stays there: give it a title that says so ("Emulator check …"), so the
server's operators can tell it from a real one.

### Dashboards

```bash
uv run scripts/trial_grafana.py start TRIAL --password S    # Grafana with a starter dashboard, http://127.0.0.1:3000
```

<img src="images/trials/grafana.png" width="900" alt="The starter dashboard: everyone's lines, the guesses drawn ahead of them, and the errors">

The dashboard reads as `student`, so it can never write. Each person is one line; the dashed lines are the
curves people drew, stored at the times they are about, so a guess runs ahead of the real line until that
catches up. It is a starting point: copy a panel and change its query.

Students who would rather code can read the same data with `pip install apache-iotdb`, over IoTDB's REST API,
or by MQTT. How a trial is laid out on the server is in the docstring of `scripts/trial_iotdb.py`.

## Limits today

- **Not yet seen on a real phone or watch.** Everything above was run on the Android emulator.
- **Heart rate reaches the phone by the minute,** through Health Connect. A live feed from the watch is not
  built.
- **Background rounds are only as regular as Android allows.** In deep sleep or battery saving, Android may stretch
  the intervals; a short interval needs a notification and Android 15 limits it to about 6 hours a day.
- **A host can administer the server.** IoTDB's right to create logins is broad. That suits a host who runs
  the server, or hosts who trust each other. A public server for strangers' trials would need a small helper
  that hands out the logins.
- **A QR code is not drawn by the app yet.** An invitation is shared as text.
