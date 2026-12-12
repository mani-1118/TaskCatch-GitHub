# TaskCatch: NLP-Powered Intelligent Task Scheduler

TaskCatch is an offline, privacy-first Android app. It reads notification previews from the apps you
choose, finds tasks and commitments in them, and schedules reminders **only after you approve**.

## Features

- **Accounts:** register, log in, log out, recovery-code password reset, lockout after repeated failures,
  profile editing, password change, account deletion
- **Task capture:** from watched apps' notifications, text shared to TaskCatch, or manual entry
- **Approval:** Approve, Edit or Reject from the app or from an approval notification; suggested times
  when a message gives a date but no clear time
- **NLP:** intent classification, date and time extraction, priority with a reason, category, people and places
- **Dashboard:** Today, Upcoming, Overdue, Needs Review, Captured, Follow-ups, Forgotten and Completed,
  with search, filter and sort
- **Recurring tasks:** daily, weekdays, weekly, monthly or custom intervals
- **Reminders:** one or several advance reminders, snooze, selectable sounds, restored after restart
- **Collision detection:** warns about overlapping tasks and suggests free slots
- **Forgotten tasks:** highlights old unapproved and overdue tasks
- **Assistant:** a rule-based, offline chat screen for querying and managing tasks
- **Google Calendar:** adds approved tasks through Android's Calendar Provider
- **Languages:** English, plus partial support for Hindi, Telugu, Tamil, Kannada, Malayalam, Bengali and Marathi

## Technology

| Item | Used |
|---|---|
| Language and UI | Java 8, XML layouts |
| NLP | Apache OpenNLP 1.9.4 (maximum entropy) and grammar rules |
| Storage | SQLite (schema version 2) |
| Reminders | AlarmManager, BroadcastReceiver |
| Capture | NotificationListenerService |
| Build | Android Gradle plugin 8.5.2, Gradle wrapper 9.7.1 |
| Android | Minimum 8.0 (API 26), target API 34 |

## Project structure

```
app/src/main/java/com/taskcatch/
  auth/       accounts and sessions
  calendar/   Google Calendar integration
  config/     settings file reader
  data/       database and repositories
  nlp/        extraction, classification, priority, language detection
  reminder/   alarms, notifications, sounds
  security/   password hashing and validation
  service/    capture, task logic, chatbot, recurrence, collisions
  ui/         screens
app/src/main/assets/   settings, vocabulary, categories, training data
app/src/test/          unit tests
```

## How it works

```
Notification / shared text
  -> noise and negation filter
  -> language detection
  -> intent classification
  -> date, time and recurrence extraction
  -> priority, category, entities, title
  -> Pending -> your approval -> reminders and calendar
```

## Setup

1. Open the `TaskCatchFinal` folder in Android Studio. The first sync needs internet.
2. Install Android SDK Platform 34 if asked.
3. Connect a phone with USB debugging enabled, or start an emulator, and press **Run**.

A ready-to-install APK can be downloaded from the Releases page of this repository.

## First use

1. Register and save the recovery code.
2. In **Settings**, enable notification access and reminder notifications.
   If Android shows "Restricted setting": App info > three-dot menu > **Allow restricted settings**.
3. In **Sources**, tick the apps to watch.
4. Optional: allow calendar access and choose your Google calendar.

Google Play Protect may block installation of a downloaded APK because the app reads notifications.

## Tests

In Android Studio, right-click `app/src/test` and choose **Run tests**. There are 22 tests covering NLP,
multilingual handling, password security and the task engines. They do not cover screens, the database,
notification capture or alarms; test those on a device.

## Privacy and security

- The app has no internet permission.
- Passwords are stored as salted PBKDF2 hashes.
- Android backup is disabled.
- Messages are kept in the app's private database and are not separately encrypted.

## Known issues

- In the assistant, a task containing "today" or "tomorrow" (for example "Call mom today") lists tasks
  instead of creating one. Start it with "Remind me to".
- An assistant message starting with a greeting gets only a greeting back.
- "sound" in a task (for example "Buy a sound bar tomorrow") shows help instead of creating it.
- The assistant's "delete" command removes the first matching task without asking for confirmation.
- On Android 12 or later, some approval-notification buttons that need to open the editor may do nothing.
  Tap the notification itself instead.
- Only part of the interface is translated; the rest stays in English.
- Calendar sync is one way, from TaskCatch to the calendar.