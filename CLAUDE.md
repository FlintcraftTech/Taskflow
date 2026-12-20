# Taskflow Basic

A simple Kotlin Android app (in `app/`) with its tasks stored in Firebase. This project does not use the Throughliner method.

## Files to read when a session opens

Read both of these at the start of every session, before answering the first message:

- `CLAUDE.md` (this file): how to work in this project.
- `QUEUE.md`: the list of upcoming work, top item next. It exists so the user never has to hold upcoming work in her head or record it herself before she can talk.

## The queue

`QUEUE.md` follows the Lelebet plugin's rules, which are given at the start of each session.

Lelebet: QUEUE.md and SPEC.md are gitignored.

Lelebet: heavy folders are kept out of sync.

## Checking the app

- Checks of what the app does on the phone are done by Claude, not walked through with the user: a separate session running Opus, started alongside this one, drives the phone over cable debugging (adb) and reports what it saw. A subagent, for this or anything else, always runs on Haiku. The user is asked to look only at what an agent cannot judge, such as how something feels in the hand, or when the phone is not plugged in.

## Commits

- One commit per change the user asked for. A change is one thing she asked for, working: something that can be described in one short sentence without "and".
- The rhythm is: build the change, install it on her phone, wait for her to say it works, then commit just that change before starting the next thing. Do this without being asked.
- If one message asks for two things, make two commits.
- Do not commit a change she has not confirmed works, and do not push unless she asks.
- Write commit messages in plain English that say what the app now does.
