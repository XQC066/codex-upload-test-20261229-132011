"use strict";

const storageKey = "qingdan.tasks.v1";
const digestKey = "qingdan.daily-digest";
const byId = (id) => document.getElementById(id);
const taskList = byId("task-list");
const storageError = byId("storage-error");
const editor = byId("editor");
const form = byId("task-form");
const titleInput = byId("task-title");
const dateInput = byId("task-date");
const dueTimeInput = byId("due-time");
const planDateInput = byId("plan-date");
const planTimeInput = byId("plan-time");
const noteInput = byId("task-note");
const noticeEnabled = byId("notice-enabled");
const noticeLeadField = byId("notice-lead-field");
const noticeLeadInput = byId("notice-lead-hours");
const noticeHelp = byId("notice-help");
const alarmMode = byId("alarm-mode");
const alarmInput = byId("alarm-at");
const editorError = byId("editor-error");
const message = byId("message");
const remindersDialog = byId("reminders-dialog");
const filterButtons = Array.from(document.querySelectorAll("[data-filter]"));
const pad = (number) => String(number).padStart(2, "0");

let filter = "today";
let previousFilter = "today";
let digestEnabled = readDigestPreference();
let viewDate = "";
let renderedMinute = -1;
let editingId = null;
let editingKind = "ordinary";
let storageReadable = true;
let tasks = readTasks();
let undoAction = null;
let undoTimer;
let drag = null;

function localDate(date = new Date()) {
  return [String(date.getFullYear()).padStart(4, "0"), pad(date.getMonth() + 1), pad(date.getDate())].join("-");
}

function localTimestamp(date = new Date()) {
  return localDate(date) + "T" + pad(date.getHours()) + ":" + pad(date.getMinutes());
}

function localDateObject(date) {
  const [year, month, day] = date.split("-").map(Number);
  return new Date(year, month - 1, day);
}

function validDate(date) {
  return typeof date === "string" && /^\d{4}-\d{2}-\d{2}$/.test(date)
    && date >= "1900-01-01" && date <= "9999-12-31" && localDate(localDateObject(date)) === date;
}

function validTime(time) {
  return typeof time === "string" && /^(?:[01]\d|2[0-3]):[0-5]\d$/.test(time);
}

function timestamp(value) {
  if (typeof value !== "string") return null;
  const [date, time, extra] = value.split("T");
  if (extra !== undefined || !validDate(date) || !validTime(time)) return null;
  const [hour, minute] = time.split(":").map(Number);
  return localDateObject(date).setHours(hour, minute, 0, 0);
}

function offsetDate(date, days) {
  const day = localDateObject(date);
  day.setDate(day.getDate() + days);
  return localDate(day);
}

function dateLabel(date) {
  const [year, month, day] = date.split("-").map(Number);
  const label = month + "月" + day + "日";
  return year === new Date().getFullYear() ? label : year + "年" + label;
}

function formatDue(task) {
  return task.date ? dateLabel(task.date) + (task.dueTime ? " " + task.dueTime : "") : "";
}

function taskDueAt(task) {
  return task.date ? timestamp(task.date + "T" + (task.dueTime || "23:59")) : null;
}

function overdue(task, now) {
  return task.date && (task.dueTime ? taskDueAt(task) <= now.getTime() : task.date < localDate(now));
}

function deadlineColor(task, now) {
  if (task.completedAt !== null || task.planDate || !task.date) return "";
  const due = taskDueAt(task);
  if (due === null) return "";
  const days = (due - now.getTime()) / 86_400_000;
  if (days <= 3) return "red";
  if (days <= 7) return "orange";
  return "yellow";
}

function defaultAlarm(date) {
  return date ? offsetDate(date, -1) + "T12:00" : "";
}

function continuousAlarmAt(task) {
  if (task.alarmMode === "default") return defaultAlarm(task.date);
  if (task.alarmMode === "custom") return task.alarmAt || "";
  return "";
}

function plannedCompletionAt(task) {
  return timestamp(task.planDate + "T" + task.planTime);
}

function validNoticeLeadHours(hours) {
  return Number.isFinite(hours) && hours >= Number(noticeLeadInput.min);
}

function noticeLeadHours(task) {
  const hours = task?.noticeLeadHours;
  return validNoticeLeadHours(hours) ? hours : Number(noticeLeadInput.defaultValue);
}

function taskNoticeEnabled(task) {
  return task.noticeEnabled ?? (task.kind !== "long");
}

function advanceNoticeAt(task) {
  if (!taskNoticeEnabled(task)) return null;
  const anchorAt = plannedCompletionAt(task) ?? timestamp(continuousAlarmAt(task));
  return anchorAt === null ? null : anchorAt - Math.round(noticeLeadHours(task) * 60) * 60_000;
}

function readTasks() {
  try {
    const saved = localStorage.getItem(storageKey);
    if (saved === null) return [];
    const parsed = JSON.parse(saved);
    if (!Array.isArray(parsed) || parsed.some((task) =>
      !task || typeof task.id !== "string" || typeof task.title !== "string"
      || typeof task.date !== "string" || typeof task.note !== "string"
      || !Number.isFinite(task.createdAt)
      || (task.completedAt !== null && !Number.isFinite(task.completedAt)))) {
      throw new Error("Invalid task data");
    }
    return parsed;
  } catch (error) {
    storageReadable = false;
    storageError.textContent = "无法读取本机待办。请关闭软件后重新打开。";
    storageError.hidden = false;
    return [];
  }
}

function saveTasks(nextTasks) {
  if (!storageReadable) return false;
  try {
    localStorage.setItem(storageKey, JSON.stringify(nextTasks));
  } catch (error) {
    storageError.textContent = "未能保存变更。请检查本机存储空间后再试。";
    storageError.hidden = false;
    return false;
  }
  tasks = nextTasks;
  storageError.hidden = true;
  syncReminders();
  render();
  return true;
}

function tag(name, className, label) {
  const element = document.createElement(name);
  if (className) element.className = className;
  if (label) element.textContent = label;
  return element;
}

function renderTask(task, now, sortDay = "") {
  const item = tag("li", "task");
  const deadline = deadlineColor(task, now);
  if (deadline) item.classList.add("deadline-" + deadline);
  const done = task.completedAt !== null;
  item.dataset.done = done;
  item.dataset.taskId = task.id;
  if (sortDay) item.dataset.sortDay = sortDay;

  const check = tag("button", "task-check");
  check.type = "button";
  check.setAttribute("aria-label", (done ? "恢复待办：" : "标记完成：") + task.title);
  check.setAttribute("aria-pressed", String(done));
  const mark = tag("span", "check-mark");
  mark.setAttribute("aria-hidden", "true");
  check.appendChild(mark);
  check.addEventListener("click", () => toggleTask(task));

  const details = tag("button", "task-details");
  details.type = "button";
  details.setAttribute("aria-label", "编辑：" + task.title);
  details.appendChild(tag("span", "task-title", task.title));
  if (task.kind === "long") {
    details.appendChild(tag("span", "task-date", "长期任务"));
  }
  if (task.planDate) {
    const label = "计划 " + dateLabel(task.planDate) + (task.planTime ? " " + task.planTime : "");
    details.appendChild(tag("span", "task-date", label));
  }
  if (task.date) {
    const late = !done && overdue(task, now);
    details.appendChild(tag("span", "task-date deadline-badge" + (late ? " late" : ""),
      (late ? "已逾期 · " : "截止 · ") + formatDue(task)));
  }
  if (task.note) details.appendChild(tag("span", "task-note", task.note));
  details.addEventListener("click", () => {
    if (task.kind === "long") openLongTermDetails(task);
    else openTaskEditor(task);
  });
  item.append(check, details);
  if (sortDay) {
    const handle = tag("button", "drag-handle", "⠿");
    handle.type = "button";
    handle.setAttribute("aria-label", "调整顺序：" + task.title);
    handle.setAttribute("aria-keyshortcuts", "ArrowUp ArrowDown");
    handle.addEventListener("pointerdown", (event) => startDrag(event, handle, item));
    handle.addEventListener("click", (event) => {
      if (event.detail === 0 || !handle.dataset.dragged) openOrderControls(item);
    });
    handle.addEventListener("keydown", (event) => {
      if (!["ArrowUp", "ArrowDown"].includes(event.key)) return;
      event.preventDefault();
      moveOne(item, event.key === "ArrowUp" ? -1 : 1);
    });
    item.appendChild(handle);
  }
  return item;
}

function renderGroup(title, group, now, style = "", sortDay = "") {
  if (group.length === 0) return;
  const section = tag("section", ("task-group " + style).trim());
  const list = tag("ul", "tasks");
  group.forEach((task) => list.appendChild(renderTask(task, now, sortDay)));
  section.append(tag("h2", "", title), list);
  taskList.appendChild(section);
}

function compareOrder(a, b, day) {
  return (a.dayOrder?.[day] ?? Infinity) - (b.dayOrder?.[day] ?? Infinity)
    || (a.planDate === day ? a.planTime || "" : a.dueTime || "")
      .localeCompare(b.planDate === day ? b.planTime || "" : b.dueTime || "")
    || a.createdAt - b.createdAt;
}

function isOnDay(task, day) {
  return task.planDate === day || task.date === day;
}

function renderAllPending(pending, now) {
  const today = localDate(now);
  const tomorrow = offsetDate(today, 1);
  const afterTomorrow = offsetDate(today, 2);
  const planned = pending.filter((task) => task.planDate).sort((a, b) =>
    a.planDate.localeCompare(b.planDate)
      || (a.planTime || "24:00").localeCompare(b.planTime || "24:00")
      || compareOrder(a, b, a.planDate));
  renderGroup("已安排", planned, now, "planned");

  const unplanned = pending.filter((task) => !task.planDate).sort((a, b) =>
    a.date.localeCompare(b.date)
      || (a.dueTime || "23:59").localeCompare(b.dueTime || "23:59")
      || a.createdAt - b.createdAt);
  if (!unplanned.length) return;
  taskList.appendChild(tag("h2", "task-list-heading", "未安排"));
  renderGroup("已逾期", unplanned.filter((task) => overdue(task, now)), now, "overdue");
  renderGroup("今天到期", unplanned.filter((task) => task.date === today && !overdue(task, now)), now);
  renderGroup("明天到期", unplanned.filter((task) => task.date === tomorrow), now);
  renderGroup("后天到期", unplanned.filter((task) => task.date === afterTomorrow), now);
  renderGroup("之后到期", unplanned.filter((task) => task.date > afterTomorrow), now);
  renderGroup("无截止时间", unplanned.filter((task) => !task.date), now);
}

function render() {
  const now = new Date();
  const today = localDate(now);
  const day = viewDate || today;
  renderedMinute = Math.floor(now.getTime() / 60000);
  byId("today-date").textContent = dateLabel(today) + " · 星期" + "日一二三四五六"[now.getDay()];
  const viewingCompleted = filter === "done";
  byId("day-picker").hidden = filter !== "today";
  byId("long-term").hidden = viewingCompleted;
  byId("progress-label").closest("section").hidden = viewingCompleted;
  byId("filters").hidden = viewingCompleted;
  byId("task-actions").hidden = viewingCompleted;
  byId("completed-back").hidden = !viewingCompleted;
  byId("view-date").value = day;
  byId("previous-day").disabled = day <= "1900-01-01";
  byId("next-day").disabled = day >= "9999-12-31";
  byId("return-today").hidden = day === today;

  renderLongTerm(tasks);
  const ordinary = tasks.filter((task) => task.kind !== "long");
  const todayTasks = ordinary.filter((task) => isOnDay(task, today));
  const finishedToday = todayTasks.filter((task) => task.completedAt !== null).length;
  const progress = todayTasks.length ? Math.round(100 * finishedToday / todayTasks.length) : 0;
  byId("done-count").textContent = finishedToday;
  byId("total-count").textContent = "/ " + todayTasks.length + " 项";
  const ringLabel = byId("progress-percent");
  ringLabel.textContent = progress + "%";
  ringLabel.parentElement.style.setProperty("--angle", progress * 3.6 + "deg");

  filterButtons.forEach((button) =>
    button.setAttribute("aria-pressed", String(button.dataset.filter === filter)));
  taskList.textContent = "";
  const done = tasks.filter((task) => task.completedAt !== null)
    .sort((a, b) => b.completedAt - a.completedAt);
  if (filter === "done") {
    renderGroup("完成记录", done, now);
  } else {
    const pending = ordinary.filter((task) => task.completedAt === null);
    if (filter === "all") {
      renderAllPending(pending, now);
    } else {
      const daily = pending.filter((task) => isOnDay(task, day)).sort((a, b) => compareOrder(a, b, day));
      if (day === today) {
        const late = pending.filter((task) => !isOnDay(task, day) && overdue(task, now));
        late.sort((a, b) => a.date.localeCompare(b.date) || compareOrder(a, b, a.date));
        renderGroup("已逾期", late, now, "overdue");
      }
      renderGroup(day === today ? "今日事项" : dateLabel(day) + "的事项", daily, now, "",
        daily.length > 1 ? day : "");
      renderGroup(day === today ? "今日已完成" : "当天已完成",
        done.filter((task) => task.kind !== "long" && localDate(new Date(task.completedAt)) === day), now);
    }
  }

  if (taskList.childElementCount === 0) {
    const empty = tag("div", "empty");
    const mark = tag("span", "clipboard-check");
    mark.setAttribute("aria-hidden", "true");
    const emptyText = {
      today: day === today ? "今天没有待办事项" : "这一天没有待办事项",
      all: "没有未完成的事项",
      done: "还没有完成记录"
    };
    empty.append(mark, tag("p", "", emptyText[filter]));
    taskList.appendChild(empty);
  }
}

function moveTask(item, target, after) {
  if (item === target || !item.isConnected || !target?.isConnected) return;
  const day = item.dataset.sortDay;
  const ids = Array.from(item.parentElement.children, (row) => row.dataset.taskId);
  const remaining = ids.filter((id) => id !== item.dataset.taskId);
  const destination = remaining.indexOf(target.dataset.taskId) + (after ? 1 : 0);
  remaining.splice(destination, 0, item.dataset.taskId);
  if (remaining.every((id, index) => id === ids[index])) return;
  const ranks = new Map(remaining.map((id, index) => [id, index]));
  if (saveTasks(tasks.map((task) => ranks.has(task.id)
    ? {...task, dayOrder: {...task.dayOrder, [day]: ranks.get(task.id)}} : task))) {
    byId("order-feedback").textContent = "已保存顺序，移到第 " + (destination + 1) + " 项";
    const row = Array.from(taskList.querySelectorAll("[data-task-id]"))
      .find((candidate) => candidate.dataset.taskId === item.dataset.taskId);
    row?.querySelector(".drag-handle")?.focus({preventScroll: true});
  }
}

function moveOne(item, direction) {
  const target = direction < 0 ? item.previousElementSibling : item.nextElementSibling;
  if (target) moveTask(item, target, direction > 0);
}

function openOrderControls(item) {
  const dialog = byId("order-dialog");
  dialog.querySelector("h2").textContent = item.querySelector(".task-title").textContent;
  for (const [id, direction] of [["order-up", -1], ["order-down", 1]]) {
    const button = byId(id);
    button.disabled = !(direction < 0 ? item.previousElementSibling : item.nextElementSibling);
    button.onclick = () => {
      dialog.close();
      moveOne(item, direction);
    };
  }
  dialog.showModal();
}

function startDrag(event, handle, item) {
  if (drag || event.button !== 0) return;
  handle.dataset.dragged = "";
  handle.setPointerCapture(event.pointerId);
  drag = {handle, item, pointerId: event.pointerId, startY: event.clientY, y: event.clientY,
    x: event.clientX, target: null, after: false, active: false};
  handle.addEventListener("pointermove", updateDrag);
  handle.addEventListener("pointerup", endDrag);
  handle.addEventListener("pointercancel", endDrag);
  handle.addEventListener("lostpointercapture", endDrag);
}

function updateDrag(event) {
  if (!drag || event.pointerId !== drag.pointerId) return;
  drag.x = event.clientX;
  drag.y = event.clientY;
  if (!drag.active && Math.abs(drag.startY - drag.y) >= 7) {
    drag.active = true;
    drag.handle.dataset.dragged = "true";
    drag.item.classList.add("dragging");
    drag.frame = requestAnimationFrame(drawDrag);
  }
}

function drawDrag() {
  if (!drag?.active) return;
  const viewport = window.innerHeight;
  if (drag.y < 92) window.scrollBy(0, -12);
  if (drag.y > viewport - 95) window.scrollBy(0, 12);
  const previous = drag.target;
  previous?.classList.remove("drop-before", "drop-after");
  const hit = document.elementFromPoint(drag.x, Math.max(0, Math.min(viewport - 1, drag.y)))?.closest("[data-sort-day]");
  const rows = drag.item.parentElement.children;
  const first = rows[0];
  const last = rows[rows.length - 1];
  const target = hit?.parentElement === drag.item.parentElement ? hit
    : drag.y < first.getBoundingClientRect().top ? first
    : drag.y > last.getBoundingClientRect().bottom ? last : null;
  drag.target = target;
  if (target && target !== drag.item) {
    const rect = target.getBoundingClientRect();
    drag.after = drag.y > rect.top + rect.height / 2;
    target.classList.add(drag.after ? "drop-after" : "drop-before");
  }
  drag.frame = requestAnimationFrame(drawDrag);
}

function endDrag(event) {
  if (!drag || drag.pointerId !== event.pointerId) return;
  const {item, target, after, handle, frame} = drag;
  drag = null;
  cancelAnimationFrame(frame);
  handle.removeEventListener("pointermove", updateDrag);
  handle.removeEventListener("pointerup", endDrag);
  handle.removeEventListener("pointercancel", endDrag);
  handle.removeEventListener("lostpointercapture", endDrag);
  item.classList.remove("dragging");
  target?.classList.remove("drop-before", "drop-after");
  if (event.type === "pointerup" && target) moveTask(item, target, after);
}

function clearMessage() {
  window.clearTimeout(undoTimer);
  message.hidden = true;
  undoAction = null;
}

function offerUndo(text, action, confirm = false) {
  clearMessage();
  byId("message-text").textContent = text;
  undoAction = action;
  byId("confirm-completion").hidden = !confirm;
  message.hidden = false;
  undoTimer = window.setTimeout(clearMessage, 7000);
}

function toggleTask(task) {
  const current = tasks.find((item) => item.id === task.id);
  if (!current) return false;
  const completedAt = current.completedAt === null ? Date.now() : null;
  if (!saveTasks(tasks.map((item) => item.id === task.id ? {...item, completedAt} : item))) return false;
  offerUndo(completedAt === null ? "已恢复为待办" : "已标记完成", () =>
    saveTasks(tasks.map((item) => item.id === task.id ? {...item, completedAt: current.completedAt} : item)),
    completedAt !== null);
  return true;
}

function editorTiming() {
  return {
    date: dateInput.value, dueTime: dueTimeInput.value,
    planDate: editingKind === "ordinary" ? planDateInput.value : "",
    planTime: editingKind === "ordinary" ? planTimeInput.value : "",
    noticeEnabled: noticeEnabled.checked,
    noticeLeadHours: noticeLeadInput.valueAsNumber,
    alarmMode: alarmMode.value, alarmAt: alarmMode.value === "custom" ? alarmInput.value : ""
  };
}

function refreshNoticePreview() {
  const timing = editorTiming();
  noticeLeadField.hidden = !timing.noticeEnabled;
  noticeLeadInput.disabled = !timing.noticeEnabled;
  if (!timing.noticeEnabled) {
    noticeHelp.textContent = "";
    return;
  }
  if (!validNoticeLeadHours(timing.noticeLeadHours)) {
    noticeHelp.textContent = "请输入提前小时数，例如 0.5 表示提前 30 分钟。";
    return;
  }
  const at = advanceNoticeAt(timing);
  if (at === null) {
    noticeHelp.textContent = "填写计划完成时刻或设置持续响铃后，将自动安排提前通知。";
    return;
  }
  if (at < timestamp("1900-01-01T00:00")) {
    noticeHelp.textContent = "按当前提前小时数计算，通知时间已过。";
    return;
  }
  const [date, time] = localTimestamp(new Date(at)).split("T");
  const source = plannedCompletionAt(timing) !== null ? "计划完成" : "持续响铃";
  const status = at <= Date.now() ? "（时间已过）" : "";
  noticeHelp.textContent = source + "前 " + timing.noticeLeadHours + " 小时 · " + dateLabel(date) + " " + time + status;
}

function refreshEditorFields() {
  const hasDate = Boolean(dateInput.value);
  dueTimeInput.disabled = !hasDate;
  dueTimeInput.required = hasDate;
  if (!hasDate) dueTimeInput.value = "";
  if (hasDate && !dueTimeInput.value) dueTimeInput.value = "12:00";
  planTimeInput.disabled = !planDateInput.value;
  if (!planDateInput.value) planTimeInput.value = "";
  alarmMode.querySelector('[value="default"]').disabled = !hasDate;
  if (!hasDate && alarmMode.value === "default") alarmMode.value = "off";
  alarmInput.hidden = alarmMode.value !== "custom";
  alarmInput.required = !alarmInput.hidden;
  const defaultAt = defaultAlarm(dateInput.value);
  byId("alarm-help").textContent = alarmMode.value === "default"
    ? dateLabel(defaultAt.slice(0, 10)) + " 12:00 仍未完成时响铃"
    : "";
  refreshNoticePreview();
}

function openTaskEditor(task = null, options = {}) {
  if (editor.open) editor.close();
  clearMessage();
  editingId = task?.id ?? null;
  editingKind = task?.kind || options.kind || "ordinary";
  delete alarmMode.dataset.touched;
  delete alarmMode.dataset.requireBeforeDue;
  form.reset();
  titleInput.setCustomValidity("");
  titleInput.value = task?.title || "";
  dateInput.value = task?.date || "";
  dueTimeInput.value = task?.dueTime || (task?.date ? "23:59" : "");
  planDateInput.value = task?.planDate || (task === null && editingKind === "ordinary" ? viewDate : "") || "";
  planTimeInput.value = task?.planTime || "";
  noteInput.value = task?.note || "";
  noticeEnabled.checked = taskNoticeEnabled(task ?? {kind: editingKind});
  noticeLeadInput.valueAsNumber = noticeLeadHours(task);
  alarmMode.value = task?.alarmMode || "off";
  alarmInput.value = task?.alarmAt || "";
  editorError.hidden = true;
  byId("plan-fields").hidden = editingKind === "long";
  byId("due-optional").textContent = editingKind === "long" ? "必填" : "选填";
  dateInput.required = editingKind === "long";
  const noun = editingKind === "long" ? "长期任务" : "事项";
  byId("editor-title").textContent = (task ? "编辑" : "添加") + noun;
  byId("save-task").textContent = task ? "保存" : "添加";
  byId("delete-task").hidden = !task;
  refreshEditorFields();
  editor.showModal();
}

function closeTaskEditor() {
  if (!editor.open) return false;
  editor.close();
  return true;
}

function closeAppDialog() {
  const modals = document.querySelectorAll("dialog[open]");
  const modal = modals[modals.length - 1];
  if (!modal) return false;
  if (window.QingdanTour?.close()) return true;
  // Dialogs that can sit above the shared editor have an explicit priority.
  if (remindersDialog.open) remindersDialog.close();
  else if (byId("order-dialog").open) byId("order-dialog").close();
  else if (window.QingdanSettings?.close()) return true;
  else if (window.QingdanAI?.closeDialog()) return true;
  else if (closeTaskEditor() || closeLongTermDetails()) return true;
  else modal.close();
  return true;
}

function openTaskFromReminder(id) {
  const task = tasks.find((item) => item.id === id);
  if (!task) return;
  while (closeAppDialog()) {
    // A notification opens its own task after dismissing any previous editor.
  }
  if (task.kind === "long") openLongTermDetails(task);
  else openTaskEditor(task);
}

function showTodayFromDigest() {
  while (closeAppDialog()) {
    // Notifications return to today's list even if a dialog was open.
  }
  filter = "today";
  viewDate = "";
  clearMessage();
  render();
  window.scrollTo(0, 0);
}

function openCompletedView() {
  if (filter !== "done") previousFilter = filter;
  filter = "done";
  render();
  window.scrollTo(0, 0);
}

function returnFromCompleted() {
  if (filter !== "done") return false;
  filter = previousFilter;
  render();
  return true;
}

function newId() {
  const values = new Uint32Array(4);
  crypto.getRandomValues(values);
  return Array.from(values, (value) => value.toString(16).padStart(8, "0")).join("");
}

function newTask(fields) {
  const task = {
    id: newId(), createdAt: Date.now(), completedAt: null,
    ...fields, noticeEnabled: taskNoticeEnabled(fields)
  };
  if (task.kind === "long") task.longStartDate = localDate();
  return task;
}

function showEditorError(text = "未能保存变更，请关闭软件后重试。") {
  editorError.textContent = text;
  editorError.hidden = false;
  editorError.scrollIntoView({block: "nearest"});
}

function setVisibleAfterAdd(additions) {
  if (additions.length === 1 && additions[0].planDate) {
    filter = "today";
    viewDate = additions[0].planDate === localDate() ? "" : additions[0].planDate;
  } else if (filter === "done" || additions.some((task) =>
    task.kind !== "long" && !isOnDay(task, viewDate || localDate()) && !overdue(task, new Date()))) {
    filter = "all";
  }
}

function saveAdditions(additions) {
  const oldFilter = filter;
  const oldDate = viewDate;
  setVisibleAfterAdd(additions);
  if (saveTasks(tasks.concat(additions))) return true;
  filter = oldFilter;
  viewDate = oldDate;
  return false;
}

form.addEventListener("submit", (event) => {
  event.preventDefault();
  const title = titleInput.value.trim();
  if (!title) {
    titleInput.setCustomValidity("请输入事项名称。");
    titleInput.reportValidity();
    return;
  }

  const existing = tasks.find((task) => task.id === editingId);
  const fields = {
    ...editorTiming(), title, note: noteInput.value.trim(), kind: editingKind
  };
  if (!validNoticeLeadHours(fields.noticeLeadHours)) fields.noticeLeadHours = noticeLeadHours(existing);
  const now = Date.now();
  const dueAt = taskDueAt(fields);
  if ((fields.date && dueAt === null) || (fields.kind === "long" && dueAt === null)) {
    showEditorError("请填写有效的截止日期和时刻。");
    return;
  }
  const changedDefault = !existing || existing.date !== fields.date || existing.dueTime !== fields.dueTime
    || existing.alarmMode !== "default";
  if (fields.alarmMode === "default" && changedDefault && dueAt > now && timestamp(defaultAlarm(fields.date)) <= now) {
    alarmMode.value = "custom";
    alarmMode.dataset.requireBeforeDue = "true";
    alarmInput.value = "";
    refreshEditorFields();
    showEditorError("默认响铃时间已过，请另选未来的响铃时间，或关闭持续响铃。");
    return;
  }
  if (fields.alarmAt && fields.alarmAt !== existing?.alarmAt && !(timestamp(fields.alarmAt) > now)) {
    showEditorError("请选择将来的响铃时间。");
    return;
  }
  if (alarmMode.dataset.requireBeforeDue && fields.alarmAt && timestamp(fields.alarmAt) >= dueAt) {
    showEditorError("请选择截止前的响铃时间。");
    return;
  }

  const saved = existing
    ? saveTasks(tasks.map((task) => task.id === existing.id ? {...task, ...fields} : task))
    : saveAdditions([newTask(fields)]);
  if (saved) closeTaskEditor();
  else showEditorError();
});

function saveImportedDrafts(drafts) {
  const additions = [];
  for (const draft of drafts) {
    const title = String(draft.title || "").trim().slice(0, 100);
    if (!title) return "请给勾选的事项填写名称。";
    const kind = draft.kind === "long" ? "long" : "ordinary";
    const date = draft.dueDate || "";
    if (kind === "long" && !date) return "请给长期任务「" + title + "」设置截止时间。";
    const dueTime = date ? draft.dueTime || "12:00" : "";
    const planDate = kind === "ordinary" ? draft.planDate || "" : "";
    const planTime = planDate ? draft.planTime || "" : "";
    if ((date && (!validDate(date) || !validTime(dueTime)))
      || (planDate && (!validDate(planDate) || (planTime && !validTime(planTime))))) {
      return "请检查「" + title + "」的日期和时间。";
    }
    const dueAt = taskDueAt({date, dueTime});
    const now = Date.now();
    const reminderAt = draft.reminderAt || "";
    const useAlarm = Boolean(date && (kind === "long" ? draft.alarmEnabled === true : draft.alarmEnabled !== false));
    if (useAlarm && reminderAt && !(timestamp(reminderAt) > now)) {
      return "请给「" + title + "」选一个将来的响铃时间。";
    }
    if (useAlarm && dueAt > now && timestamp(defaultAlarm(date)) <= now
      && (!reminderAt || timestamp(reminderAt) >= dueAt)) {
      return "「" + title + "」的默认响铃时间已过，请另选截止前的时间或关闭响铃。";
    }
    additions.push(newTask({
      title, note: String(draft.note || "").slice(0, 1000), date, dueTime, planDate, planTime,
      kind, alarmMode: useAlarm ? (reminderAt ? "custom" : "default") : "off",
      alarmAt: useAlarm ? reminderAt : ""
    }));
  }
  if (!additions.length) return "请至少勾选一项。";
  return saveAdditions(additions) || "未能保存，请检查本机存储后再试。";
}

function reminderEntries() {
  const firstLocalTime = timestamp("1900-01-01T00:00");
  return tasks.filter((item) => item.completedAt === null).flatMap((task) => {
    const noticeAt = advanceNoticeAt(task);
    const alarmLocalAt = continuousAlarmAt(task);
    const alarmAt = timestamp(alarmLocalAt);
    const entries = [];
    if (noticeAt !== null && noticeAt >= firstLocalTime) {
      entries.push({
        id: task.id, title: task.title, kind: "notice",
        localAt: localTimestamp(new Date(noticeAt)), at: noticeAt
      });
    }
    if (alarmAt !== null) {
      entries.push({id: task.id, title: task.title, kind: "alarm", localAt: alarmLocalAt, at: alarmAt});
    }
    return entries;
  });
}

function applyReminderStatus(status, active = false) {
  const disabled = !status || status.success === false;
  const banners = [];
  if (disabled) banners.push("提醒调度失败，请重新打开应用检查。");
  else {
    if (!status.notifications) banners.push("通知权限未开启，提醒无法正常显示和响铃。");
    if (!status.exact) banners.push("精确提醒权限未开启，提醒可能延迟。");
  }
  const error = byId("reminder-error");
  error.textContent = active ? banners.join(" ") : "";
  error.hidden = !error.textContent;
  byId("reminders-status").textContent = disabled ? "暂时无法读取系统提醒状态。"
    : banners.join(" ") || "通知和精确提醒已开启。";
  byId("permission-notice").hidden = status?.notifications === true;
  byId("system-notice-settings").hidden = status?.notifications === true;
  byId("permission-exact").hidden = status?.exact === true;
  byId("permission-fullscreen").hidden = status?.fullScreen === true;
}

function readDigestPreference() {
  try {
    return localStorage.getItem(digestKey) !== "off";
  } catch (error) {
    return true;
  }
}

function digestTasks() {
  return tasks.filter((task) => task.completedAt === null && (task.planDate || task.date))
    .map((task) => ({
      title: task.title, date: task.date, dueTime: task.dueTime || "",
      planDate: task.planDate || "", planTime: task.planTime || "", kind: task.kind || "ordinary"
    }));
}

function syncReminders() {
  const service = window.AndroidReminders;
  if (!storageReadable || !service) return;
  const entries = reminderEntries();
  const digest = digestEnabled ? digestTasks() : [];
  const active = entries.some((entry) => entry.at > Date.now())
    || digest.some((task) => task.date >= localDate() || task.planDate >= localDate());
  try {
    const status = JSON.parse(service.sync(JSON.stringify(entries)));
    if (service.syncDailyDigest) {
      const daily = JSON.parse(service.syncDailyDigest(JSON.stringify({enabled: digestEnabled, tasks: digest})));
      status.success = status.success !== false && daily.success !== false;
    }
    applyReminderStatus(status, active);
  } catch (error) {
    applyReminderStatus(null, active);
  }
}

function showReminderSettings() {
  byId("digest-enabled").checked = digestEnabled;
  const service = window.AndroidReminders;
  if (service) {
    syncReminders();
  } else {
    byId("reminders-status").textContent = "请在安卓应用里查看系统提醒权限。";
    for (const id of ["permission-notice", "system-notice-settings", "permission-exact", "permission-fullscreen"]) {
      byId(id).hidden = true;
    }
  }
  remindersDialog.showModal();
}

byId("delete-task").addEventListener("click", () => {
  const removed = tasks.find((task) => task.id === editingId);
  if (!removed) return;
  if (saveTasks(tasks.filter((task) => task.id !== removed.id))) {
    closeTaskEditor();
    offerUndo("已删除事项", () => saveTasks(tasks.concat(removed)));
  } else {
    showEditorError();
  }
});

function selectDate(date) {
  if (!validDate(date)) {
    byId("view-date").value = viewDate || localDate();
    return;
  }
  viewDate = date === localDate() ? "" : date;
  render();
}

filterButtons.forEach((button) => button.addEventListener("click", () => {
  filter = button.dataset.filter;
  if (filter === "today") viewDate = "";
  render();
}));
byId("view-date").addEventListener("change", (event) => selectDate(event.target.value));
byId("previous-day").addEventListener("click", () => selectDate(offsetDate(viewDate || localDate(), -1)));
byId("next-day").addEventListener("click", () => selectDate(offsetDate(viewDate || localDate(), 1)));
byId("return-today").addEventListener("click", () => selectDate(localDate()));
byId("add-task").addEventListener("click", () => openTaskEditor());
byId("close-editor").addEventListener("click", closeTaskEditor);
byId("close-order").addEventListener("click", () => byId("order-dialog").close());
byId("undo").addEventListener("click", () => {
  if (undoAction && undoAction()) clearMessage();
});
byId("confirm-completion").addEventListener("click", clearMessage);
byId("completed-back").addEventListener("click", returnFromCompleted);
titleInput.addEventListener("input", () => titleInput.setCustomValidity(""));
dateInput.addEventListener("change", () => {
  if (dateInput.value && editingKind === "ordinary" && !tasks.find((task) => task.id === editingId)?.date
    && !alarmMode.dataset.touched) {
    alarmMode.querySelector('[value="default"]').disabled = false;
    alarmMode.value = "default";
  }
  refreshEditorFields();
});
alarmMode.addEventListener("change", () => {
  alarmMode.dataset.touched = "true";
  refreshEditorFields();
});
planDateInput.addEventListener("change", refreshEditorFields);
for (const field of [noticeEnabled, planTimeInput, alarmInput]) field.addEventListener("change", refreshNoticePreview);
noticeLeadInput.addEventListener("input", refreshNoticePreview);
byId("open-settings").addEventListener("click", () => window.QingdanSettings.open());
byId("close-reminders").addEventListener("click", () => remindersDialog.close());
byId("digest-enabled").addEventListener("change", (event) => {
  const enabled = event.target.checked;
  try {
    localStorage.setItem(digestKey, enabled ? "on" : "off");
  } catch (error) {
    event.target.checked = digestEnabled;
    byId("reminders-status").textContent = "无法保存摘要设置，请稍后重试。";
    return;
  }
  digestEnabled = enabled;
  syncReminders();
});
byId("permission-notice").addEventListener("click", () => window.AndroidReminders?.requestNotifications());
byId("system-notice-settings").addEventListener("click", () => window.AndroidReminders?.openNotificationSettings());
byId("permission-exact").addEventListener("click", () => window.AndroidReminders?.openExactAlarmSettings());
byId("permission-fullscreen").addEventListener("click", () => window.AndroidReminders?.openFullScreenSettings());
byId("ai-import").addEventListener("click", () => window.QingdanAI.importScreenshot());
byId("audio-import").addEventListener("click", () => window.QingdanAI.importAudio());

function refreshApp() {
  syncReminders();
  if (renderedMinute !== Math.floor(Date.now() / 60000) && !drag) render();
}

document.addEventListener("visibilitychange", () => {
  if (document.visibilityState === "visible") refreshApp();
});
window.setInterval(() => {
  if (renderedMinute !== Math.floor(Date.now() / 60000) && !drag) render();
}, 15000);
render();
syncReminders();
