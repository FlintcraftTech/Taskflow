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
  "This is Alex's Taskflow to-do app. Tasks sit in four lists: today, tomorrow, soon and later. " +
  "Call list_tasks first to see the tasks and their ids, then use the other tools to add, tick, move, rename or delete them. " +
  "Only change tasks when Alex asks, and ask before deleting.";

const tasks = () => userDoc().collection("tasks");

/** The day it is for Alex right now, as YYYY-MM-DD. The day turns over at her "Day starts at" time, not midnight. */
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
        "Show the tasks in the four lists, top to bottom as the app shows them, with each task's id. " +
        "Leaves out tasks ticked on earlier days. Give a list to see just that one.",
      inputSchema: { list: z.enum(LISTS).optional().describe("Only this list. Leave out for all four.") },
    },
    async ({ list }) => {
      const today = await currentDay();
      const snap = await tasks().get();
      const result = { today, lists: {} };
      for (const name of list ? [list] : LISTS) result.lists[name] = [];
      snap.docs
        .map((doc) => ({ id: doc.id, ...doc.data() }))
        // An entry with endDay is only a record of past days; one ticked on an earlier day is history.
        .filter((task) => !task.endDay && !(task.done && task.doneDay && task.doneDay < today))
        .sort((a, b) => (a.order ?? a.createdAt ?? 0) - (b.order ?? b.createdAt ?? 0))
        .forEach((task) => {
          const shown = shownIn(task, today);
          if (result.lists[shown]) result.lists[shown].push({ id: task.id, title: task.title, done: !!task.done });
        });
      return text(result);
    },
  );

  server.registerTool(
    "add_task",
    {
      description: "Add a new task to the bottom of a list.",
      inputSchema: {
        title: z.string().min(1).describe("The task, in Alex's words."),
        list: z.enum(LISTS).default("today").describe("Which list it goes in."),
      },
    },
    async ({ title, list }) => {
      const today = await currentDay();
      const now = Date.now();
      const ref = await tasks().add({
        order: now,
        title: title.trim(),
        list,
        day: dayFor(list, today),
        done: false,
        doneDay: null,
        createdAt: now,
      });
      return text(`Added "${title.trim()}" to ${list} (id ${ref.id}).`);
    },
  );

  server.registerTool(
    "set_task_done",
    {
      description: "Tick a task as done, or untick it.",
      inputSchema: {
        id: z.string().describe("The task's id, from list_tasks."),
        done: z.boolean().default(true).describe("True to tick, false to untick."),
      },
    },
    async ({ id, done }) => {
      const task = await findTask(id);
      if (!task) return failure(`No task has the id ${id}. Call list_tasks for the current ids.`);
      await tasks().doc(id).update({ done, doneDay: done ? await currentDay() : null });
      return text(`${done ? "Ticked" : "Unticked"} "${task.title}".`);
    },
  );

  server.registerTool(
    "move_task",
    {
      description: "Move a task to the bottom of another list.",
      inputSchema: {
        id: z.string().describe("The task's id, from list_tasks."),
        list: z.enum(LISTS).describe("The list to move it to."),
      },
    },
    async ({ id, list }) => {
      const task = await findTask(id);
      if (!task) return failure(`No task has the id ${id}. Call list_tasks for the current ids.`);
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
        await tasks().add({
          order: now,
          title: task.title,
          list,
          day: dayFor(list, today),
          done: false,
          doneDay: null,
          createdAt: now,
        });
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
      description: "Delete a task for good. It cannot be brought back, so ask Alex first.",
      inputSchema: { id: z.string().describe("The task's id, from list_tasks.") },
    },
    async ({ id }) => {
      const task = await findTask(id);
      if (!task) return failure(`No task has the id ${id}. Call list_tasks for the current ids.`);
      await tasks().doc(id).delete();
      return text(`Deleted "${task.title}".`);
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
