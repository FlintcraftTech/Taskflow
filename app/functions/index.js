// The Taskflow Basic MCP server: lets Claude read and change the same tasks the phone app shows.
// It runs as one Firebase Cloud Function and talks to the same Firestore database as the app.

import { timingSafeEqual } from "node:crypto";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StreamableHTTPServerTransport } from "@modelcontextprotocol/sdk/server/streamableHttp.js";
import { initializeApp } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { onRequest } from "firebase-functions/v2/https";
import { defineSecret, defineString } from "firebase-functions/params";
import { z } from "zod";

initializeApp();
const db = getFirestore();

// The one account whose tasks this server works on. An ID, not a password. It is read from the
// OWNER_UID line in functions/.env, a file that stays on the PC and is never committed.
const OWNER_UID = defineString("OWNER_UID");
const userDoc = () => db.collection("users").doc(OWNER_UID.value());

// The password a caller must send, kept in Google's Secret Manager and never in this code.
const MCP_SECRET = defineSecret("MCP_SECRET");

const DEFAULT_DAY_START = 3 * 60;
const DEFAULT_TIME_ZONE = "Australia/Melbourne";
const LISTS = ["today", "tomorrow", "soon", "later"];

const INSTRUCTIONS =
  "This is the user's Taskflow to-do app, and it is where their tasks live. " +
  "Whenever the user asks about their tasks, to-dos, subtasks, their list, or what is on today or tomorrow, or asks to add, tick, move or change one, use these tools. " +
  "Unless the user has said their tasks are kept somewhere else, check here first: it is quicker than looking through files on their computer. " +
  "Tasks sit in four lists: today, tomorrow, soon and later. " +
  "Today and tomorrow are for what the user plans to do on those days. " +
  "Soon is for tasks not on today or tomorrow that the user can feasibly do in the next seven days. " +
  "Later is for everything after that. " +
  "Call list_tasks first to see the tasks and their ids, then use the other tools to add, tick, move, rename or delete them. " +
  "A task can have subtasks, one level deep: list_tasks shows them under their task, and add_task with a parent adds one. " +
  "A subtask has its own id and is ticked, renamed and deleted like any task; it moves only with its parent. " +
  "The user can also keep projects: a list of names in an order they set, each a piece of work or a part of life. " +
  "A task can belong to one project and still sits in one of the four lists, keeping its project when it moves between them. " +
  "list_projects shows the projects in order, list_tasks shows each task's project and can show one project alone, add_task can put a new task in a project, and set_task_project changes or clears the project of a task. " +
  "Only add a project when the user asks for one. " +
  "Only change tasks when the user asks, and ask before deleting.";

const tasks = () => userDoc().collection("tasks");

/** The day it is for the user right now, as YYYY-MM-DD. The day turns over at their "Day starts at" time, not midnight. */
async function currentDay() {
  const snap = await userDoc().collection("settings").doc("app").get();
  const dayStart = snap.get("dayStartMinutes") ?? DEFAULT_DAY_START;
  const timeZone = snap.get("timeZone") ?? DEFAULT_TIME_ZONE;
  return dayOf(Date.now(), dayStart, timeZone);
}

function dayOf(millis, dayStart, timeZone) {
  // en-CA writes dates as YYYY-MM-DD.
  return new Intl.DateTimeFormat("en-CA", { timeZone }).format(new Date(millis - dayStart * 60_000));
}

function addDays(day, count) {
  const date = new Date(day + "T00:00:00Z");
  date.setUTCDate(date.getUTCDate() + count);
  return date.toISOString().slice(0, 10);
}

/** The list a task shows in today: a tomorrow task whose day has come shows in today. Matches the app. */
function shownIn(task, today) {
  if (task.list === "tomorrow" && task.day && task.day <= today) return "today";
  return LISTS.includes(task.list) ? task.list : "today";
}

/** The first day a task put in [list] is on the Today page; soon and later have none yet. */
function dayFor(list, today) {
  if (list === "today") return today;
  if (list === "tomorrow") return addDays(today, 1);
  return null;
}

const text = (value) => ({
  content: [{ type: "text", text: typeof value === "string" ? value : JSON.stringify(value, null, 2) }],
});
const failure = (message) => ({ content: [{ type: "text", text: message }], isError: true });

const projects = () => userDoc().collection("projects");

/** The user's projects, in their order. */
async function loadProjects() {
  const snap = await projects().get();
  return snap.docs
    .map((doc) => ({ id: doc.id, name: doc.get("name") ?? "", order: doc.get("order") ?? 0 }))
    .sort((a, b) => a.order - b.order);
}

/** The project called [name], whatever its capitals, or null if there is none. */
async function findProject(name) {
  const wanted = name.trim().toLowerCase();
  return (await loadProjects()).find((project) => project.name.trim().toLowerCase() === wanted) ?? null;
}

const noProject = async (name) => {
  const names = (await loadProjects()).map((project) => `"${project.name}"`).join(", ");
  return failure(`There is no project called "${name}". ${names ? `The projects are: ${names}.` : "There are no projects yet."}`);
};

async function findTask(id) {
  const snap = await tasks().doc(id).get();
  return snap.exists ? { id: snap.id, ...snap.data() } : null;
}

function buildServer() {
  const server = new McpServer({ name: "taskflow-basic", version: "1.0.0" }, { instructions: INSTRUCTIONS });

  server.registerTool(
    "list_tasks",
    {
      description:
        "Show the user's tasks (their to-do list): the four lists, top to bottom as the app shows them, with each task's id. " +
        "Start here for anything about the user's tasks, to-dos or subtasks. " +
        "A task's subtasks are listed under it, each with its own id. " +
        "A task that belongs to a project has the project's name on it. " +
        "Leaves out tasks and subtasks ticked on earlier days. Give a list to see just that one, or a project to see just its tasks.",
      inputSchema: {
        list: z.enum(LISTS).optional().describe("Only this list. Leave out for all four."),
        project: z.string().optional().describe("Only the tasks of the project with this name, from list_projects."),
      },
    },
    async ({ list, project }) => {
      const today = await currentDay();
      const all = await loadProjects();
      const names = Object.fromEntries(all.map((one) => [one.id, one.name]));
      const only = project ? await findProject(project) : null;
      if (project && !only) return noProject(project);
      const snap = await tasks().get();
      const result = { today, lists: {} };
      if (only) result.project = only.name;
      for (const name of list ? [list] : LISTS) result.lists[name] = [];
      const current = snap.docs
        .map((doc) => ({ id: doc.id, ...doc.data() }))
        // An entry with endDay is only a record of past days; one ticked on an earlier day is history.
        .filter((task) => !task.endDay && !(task.done && task.doneDay && task.doneDay < today))
        .sort((a, b) => (a.order ?? a.createdAt ?? 0) - (b.order ?? b.createdAt ?? 0));
      // Subtasks, gathered under the id of the task each sits under.
      const subtasks = {};
      for (const task of current) {
        if (task.parent) (subtasks[task.parent] ??= []).push({ id: task.id, title: task.title, done: !!task.done });
      }
      for (const task of current) {
        if (task.parent) continue;
        const shown = shownIn(task, today);
        if (!result.lists[shown]) continue;
        if (only && task.project !== only.id) continue;
        const entry = { id: task.id, title: task.title, done: !!task.done };
        if (!only && names[task.project]) entry.project = names[task.project];
        if (subtasks[task.id]) entry.subtasks = subtasks[task.id];
        result.lists[shown].push(entry);
      }
      return text(result);
    },
  );

  server.registerTool(
    "add_task",
    {
      description:
        "Add a new task (a to-do) for the user to the bottom of a list, and get back its id. Give a project to put it in that project. " +
        "Give a parent to add it instead as a subtask, at the bottom of that task's subtasks.",
      inputSchema: {
        title: z.string().min(1).describe("The task, in the user's words."),
        list: z.enum(LISTS).default("today").describe("Which list it goes in. Ignored for a subtask, which sits with its parent."),
        parent: z.string().optional().describe("For a subtask: the id of the task it goes under, from list_tasks."),
        project: z.string().optional().describe("The name of the project it belongs to, from list_projects. Ignored for a subtask."),
      },
    },
    async ({ title, list, parent, project }) => {
      const today = await currentDay();
      const now = Date.now();
      if (parent) {
        const over = await findTask(parent);
        if (!over) return failure(`No task has the id ${parent}. Call list_tasks for the current ids.`);
        if (over.parent) return failure(`"${over.title}" is itself a subtask, and a subtask cannot have subtasks.`);
        if (over.done || over.endDay) return failure(`"${over.title}" is already finished, so it cannot be given subtasks.`);
        const ref = await tasks().add({
          order: now,
          title: title.trim(),
          // A subtask is shown wherever its parent is; these two are only a copy from the day it was added.
          list: over.list ?? "today",
          day: over.day ?? null,
          done: false,
          doneDay: null,
          createdAt: now,
          parent,
        });
        return text(`Added "${title.trim()}" as a subtask of "${over.title}" (id ${ref.id}).`);
      }
      const into = project ? await findProject(project) : null;
      if (project && !into) return noProject(project);
      const ref = await tasks().add({
        order: now,
        title: title.trim(),
        list,
        day: dayFor(list, today),
        done: false,
        doneDay: null,
        createdAt: now,
        project: into?.id ?? null,
      });
      return text(`Added "${title.trim()}" to ${list}${into ? `, in the project "${into.name}"` : ""} (id ${ref.id}).`);
    },
  );

  server.registerTool(
    "list_projects",
    {
      description:
        "Show the user's projects, in the order the user has put them, with how many tasks still to do each has. " +
        "Also says how many tasks still to do have no project.",
      inputSchema: {},
    },
    async () => {
      const today = await currentDay();
      const all = await loadProjects();
      const snap = await tasks().get();
      const open = snap.docs.map((doc) => doc.data()).filter((task) => !task.parent && !task.done && !task.endDay);
      const known = new Set(all.map((project) => project.id));
      return text({
        today,
        projects: all.map((project) => ({
          name: project.name,
          tasksToDo: open.filter((task) => task.project === project.id).length,
        })),
        tasksWithNoProject: open.filter((task) => !known.has(task.project)).length,
      });
    },
  );

  server.registerTool(
    "add_project",
    {
      description: "Add a new project to the bottom of the user's projects. A project is only a name. Only when the user asks for one.",
      inputSchema: { name: z.string().min(1).describe("The project's name, in the user's words.") },
    },
    async ({ name }) => {
      if (await findProject(name)) return failure(`There is already a project called "${name.trim()}".`);
      const now = Date.now();
      await projects().add({ name: name.trim(), order: now, createdAt: now });
      return text(`Added the project "${name.trim()}".`);
    },
  );

  server.registerTool(
    "set_task_project",
    {
      description:
        "Put a task in a project, or take it out of its project. The task stays in the list it is in. A subtask has no project of its own.",
      inputSchema: {
        id: z.string().describe("The task's id, from list_tasks."),
        project: z.string().optional().describe("The project's name, from list_projects. Leave out to take the task out of its project."),
      },
    },
    async ({ id, project }) => {
      const task = await findTask(id);
      if (!task) return failure(`No task has the id ${id}. Call list_tasks for the current ids.`);
      if (task.parent) return failure(`"${task.title}" is a subtask: it goes with the task it sits under.`);
      const into = project ? await findProject(project) : null;
      if (project && !into) return noProject(project);
      await tasks().doc(id).update({ project: into?.id ?? null });
      return text(into ? `Put "${task.title}" in the project "${into.name}".` : `Took "${task.title}" out of its project.`);
    },
  );

  server.registerTool(
    "set_task_done",
    {
      description:
        "Tick a task as done, or untick it. Ticking a task's last subtask still to do ticks the task too, and unticking a subtask of a ticked task unticks the task.",
      inputSchema: {
        id: z.string().describe("The task's id, from list_tasks."),
        done: z.boolean().default(true).describe("True to tick, false to untick."),
      },
    },
    async ({ id, done }) => {
      const task = await findTask(id);
      if (!task) return failure(`No task has the id ${id}. Call list_tasks for the current ids.`);
      const today = await currentDay();
      await tasks().doc(id).update({ done, doneDay: done ? today : null });
      let also = "";
      // Same rule as the app: ticking the last subtask still to do ticks its task, and unticking a
      // subtask of a ticked task unticks the task. A parent with endDay is only a record of past days.
      const over = task.parent ? await findTask(task.parent) : null;
      if (over && !over.endDay) {
        if (done && !over.done) {
          const under = await tasks().where("parent", "==", over.id).get();
          if (under.docs.every((doc) => doc.id === id || doc.get("done"))) {
            await tasks().doc(over.id).update({ done: true, doneDay: today });
            also = ` That was its last subtask, so "${over.title}" is ticked too.`;
          }
        } else if (!done && over.done) {
          await tasks().doc(over.id).update({ done: false, doneDay: null });
          also = ` "${over.title}" is unticked too, as it has a subtask still to do.`;
        }
      }
      return text(`${done ? "Ticked" : "Unticked"} "${task.title}".${also}`);
    },
  );

  server.registerTool(
    "move_task",
    {
      description: "Move a task to the bottom of another list. Its subtasks go with it. A subtask cannot be moved on its own.",
      inputSchema: {
        id: z.string().describe("The task's id, from list_tasks."),
        list: z.enum(LISTS).describe("The list to move it to."),
      },
    },
    async ({ id, list }) => {
      const task = await findTask(id);
      if (!task) return failure(`No task has the id ${id}. Call list_tasks for the current ids.`);
      if (task.parent) return failure(`"${task.title}" is a subtask: it moves only with the task it sits under.`);
      const snap = await userDoc().collection("settings").doc("app").get();
      const dayStart = snap.get("dayStartMinutes") ?? DEFAULT_DAY_START;
      const timeZone = snap.get("timeZone") ?? DEFAULT_TIME_ZONE;
      const today = dayOf(Date.now(), dayStart, timeZone);
      const now = Date.now();

      // Same rule as the app: an unfinished task that sat on Today on earlier days stays behind as
      // the record of those days, and a fresh task carries on in the new list.
      const onTodayTomorrow = task.list === "today" || task.list === "tomorrow";
      const first = onTodayTomorrow ? (task.day ?? dayOf(task.createdAt ?? now, dayStart, timeZone)) : task.doneDay;
      const carriedOver =
        !task.done && !task.endDay && list !== "today" && shownIn(task, today) === "today" && first && first < today;
      if (carriedOver) {
        await tasks().doc(id).update({ endDay: addDays(today, -1) });
        const fresh = await tasks().add({
          order: now,
          title: task.title,
          list,
          day: dayFor(list, today),
          done: false,
          doneDay: null,
          createdAt: now,
          project: task.project ?? null,
        });
        // The subtasks still to do carry on under the fresh task; ticked ones stay as the record.
        const under = await tasks().where("parent", "==", id).get();
        await Promise.all(under.docs.filter((doc) => !doc.get("done")).map((doc) => doc.ref.update({ parent: fresh.id })));
      } else {
        await tasks().doc(id).update({ list, day: dayFor(list, today), order: now });
      }
      return text(`Moved "${task.title}" to ${list}.`);
    },
  );

  server.registerTool(
    "rename_task",
    {
      description: "Change a task's wording.",
      inputSchema: {
        id: z.string().describe("The task's id, from list_tasks."),
        title: z.string().min(1).describe("The new wording."),
      },
    },
    async ({ id, title }) => {
      const task = await findTask(id);
      if (!task) return failure(`No task has the id ${id}. Call list_tasks for the current ids.`);
      await tasks().doc(id).update({ title: title.trim() });
      return text(`Renamed "${task.title}" to "${title.trim()}".`);
    },
  );

  server.registerTool(
    "delete_task",
    {
      description:
        "Delete a task for good, along with its subtasks that are still to do. It cannot be brought back, so ask the user first.",
      inputSchema: { id: z.string().describe("The task's id, from list_tasks.") },
    },
    async ({ id }) => {
      const task = await findTask(id);
      if (!task) return failure(`No task has the id ${id}. Call list_tasks for the current ids.`);
      await tasks().doc(id).delete();
      // Its subtasks still to do go with it; ticked ones stay in the record of their day, as in the app.
      const under = await tasks().where("parent", "==", id).get();
      const open = under.docs.filter((doc) => !doc.get("done"));
      await Promise.all(open.map((doc) => doc.ref.delete()));
      const also = open.length ? ` and ${open.length} subtask${open.length === 1 ? "" : "s"} still to do` : "";
      return text(`Deleted "${task.title}"${also}.`);
    },
  );

  return server;
}

/** True if the caller sent the password, either as a Bearer header or as the last part of the address. */
function allowed(req) {
  const expected = Buffer.from(MCP_SECRET.value().trim());
  const header = req.get("authorization") ?? "";
  const fromHeader = header.toLowerCase().startsWith("bearer ") ? header.slice(7).trim() : "";
  const fromPath = req.path.split("/").filter(Boolean).pop() ?? "";
  return [fromHeader, fromPath].some((given) => {
    const buffer = Buffer.from(given);
    return buffer.length === expected.length && timingSafeEqual(buffer, expected);
  });
}

export const mcp = onRequest(
  { region: "us-central1", secrets: [MCP_SECRET], invoker: "public", maxInstances: 2, memory: "256MiB" },
  async (req, res) => {
    if (!allowed(req)) {
      res.status(401).json({ error: "Not allowed." });
      return;
    }
    if (req.method !== "POST") {
      res.status(405).set("Allow", "POST").json({
        jsonrpc: "2.0",
        error: { code: -32000, message: "Method not allowed." },
        id: null,
      });
      return;
    }
    // Each request gets its own short-lived server: nothing is remembered between calls.
    const server = buildServer();
    const transport = new StreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
    res.on("close", () => {
      transport.close();
      server.close();
    });
    await server.connect(transport);
    await transport.handleRequest(req, res, req.body);
  },
);
