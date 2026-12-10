# Queue

Upcoming work for Taskflow Basic. The top item is next.

1. Goals and dates. Tasks get a day, meaning the day the task is actually done. Soon shows the five days after tomorrow and Later shows everything after that. A Goals page follows Later. A goal is a supertask: where tasks can have subtasks, they can also sit under a goal. Only goals can have a due date, and due dates appear only on the Goals page and to Claude, so that days are never used as due dates. Keep it as simple as possible. Subtasks are built: a subtask is a task with a `parent` field holding the id of the task it sits under, and a task can link to its goal the same way.
2. Freemium: the app is free, and switching on AI (the MCP connection to Claude) is the paid option. AI is off unless someone has paid and switched it on, which also serves people who do not want to use AI. Needs a way to take payment, and the server must check that the person has paid before answering. Tasks stay in Firebase either way, so the setting should say plainly that switching AI off does not move tasks onto the phone: they are still kept in Google's cloud. Needs the server to work per person first, since today it serves one account only.
3. Ticking all of a task's subtasks always ticks the task itself.

## Ideas, not yet queued

- Make Claude chats reach for Taskflow first. Asked to add a subtask, a new chat went looking through files on the computer and only used the Taskflow connector once told to; Alex says this happens most of the time. Tried 11 Dec 2026: the server's description of itself and its tools now says plainly that her tasks live here, and it made no difference. The likely cause is chat's memory still pointing at tasks.md; cleaning that up is queued in Lelebet.
- Tell the two Taskflows on the phone apart by name too: rename this app to "Taskflow Basic", or uninstall the old September app (com.example.taskflow) if it is no longer needed.
- A README and a licence for the public repo (FlintcraftTech/Taskflow), which currently has neither.
- Features the old app had that this one doesn't: dates on Soon and Later, projects, repeats, search.
