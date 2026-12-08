# Taskflow Basic

A simple Kotlin Android app (in `app/`) with its tasks stored in Firebase. This project does not use the Throughliner method.

## Files to read when a session opens

Read both of these at the start of every session, before answering the first message:

- `CLAUDE.md` (this file): how to work in this project.
- `QUEUE.md`: the list of upcoming work, top item next. It exists so the user never has to hold upcoming work in her head or record it herself before she can talk.

## The queue

- Keep `QUEUE.md` up to date without being asked: add work that comes up in conversation and isn't being done right now, and remove an item once it is done and committed.
- She talks to it in ordinary words ("queue that", "what's in the queue?"). There are no skills or steps to follow.
- Feel free to recommend which item should come next and say why in a line, and to suggest new items when you notice something worth doing. Suggestions she hasn't agreed to go under "Ideas, not yet queued", not in the numbered list.
- Reordering the numbered list is her call: recommend, then move things when she agrees.

## Commits

- One commit per change the user asked for. A change is one thing she asked for, working: something that can be described in one short sentence without "and".
- The rhythm is: build the change, install it on her phone, wait for her to say it works, then commit just that change before starting the next thing. Do this without being asked.
- If one message asks for two things, make two commits.
- Do not commit a change she has not confirmed works, and do not push unless she asks.
- Write commit messages in plain English that say what the app now does.
