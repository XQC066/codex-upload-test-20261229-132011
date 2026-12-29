(() => {
  "use strict";

  const dayMillis = 86400000;
  const historyPage = 14;
  let detailId = null;
  let detailDialog;
  let historyVisible = false;
  let historyLimit = historyPage;
  const aiResults = new Map();

  function el(name, className, content) {
    const node = document.createElement(name);
    if (className) node.className = className;
    if (content) node.textContent = content;
    return node;
  }

  function button(text, style, action) {
    const control = el("button", style, text);
    control.type = "button";
    control.addEventListener("click", action);
    return control;
  }

  function dayNumber(day) {
    return Date.parse(day + "T00:00:00Z") / dayMillis;
  }

  function dayFromNumber(number) {
    return new Date(number * dayMillis).toISOString().slice(0, 10);
  }

  function previousDay(day) {
    return dayFromNumber(dayNumber(day) - 1);
  }

  function startDay(task) {
    return task.longStartDate || localDate(new Date(task.createdAt));
  }

  function endDay(task) {
    if (task.completedAt === null) return task.date;
    return [task.date, localDate(new Date(task.completedAt))].sort()[0];
  }

  function withinCycle(task, day) {
    return startDay(task) <= day && day <= endDay(task);
  }

  function taskHabits(task) {
    return task.habits || [];
  }

  function dayRecords(task, day) {
    return task.checkins && task.checkins[day] ? task.checkins[day] : {};
  }

  function isScheduled(habit, day) {
    return habit.from <= day && (!habit.retiredOn || day < habit.retiredOn);
  }

  function habitsOn(task, day) {
    const records = dayRecords(task, day);
    return taskHabits(task).filter((habit) =>
      records[habit.id] || (withinCycle(task, day) && isScheduled(habit, day)));
  }

  function changeTask(task, changes) {
    return saveTasks(tasks.map((item) =>
      item.id === task.id ? Object.assign({}, item, changes) : item));
  }

  function updateCheckIn(task, habit, day) {
    const today = localDate();
    if (task.completedAt !== null || !withinCycle(task, day)
      || (day !== today && day !== previousDay(today))) return;
    const records = Object.assign({}, dayRecords(task, day));
    if (records[habit.id]) delete records[habit.id];
    else if (isScheduled(habit, day)) records[habit.id] = day === today ? "done" : "late";
    const checkins = Object.assign({}, task.checkins);
    if (Object.keys(records).length) checkins[day] = records;
    else delete checkins[day];
    changeTask(task, {checkins});
  }

  function elapsedSummary(task, from, until) {
    const days = Math.max(0, dayNumber(until) - dayNumber(from) + 1);
    const habitSummary = taskHabits(task).map((habit) => {
      const start = habit.from > from ? habit.from : from;
      const end = habit.retiredOn && habit.retiredOn <= until
        ? previousDay(habit.retiredOn) : until;
      return {
        habit,
        scheduled: days ? Math.max(0, dayNumber(end) - dayNumber(start) + 1) : 0,
        completed: 0
      };
    });
    let fullyCompletedDays = 0;
    for (const [day, records] of Object.entries(task.checkins || {})) {
      if (day < from || day > until) continue;
      const dayHabits = habitSummary.filter(({habit}) => records[habit.id] || isScheduled(habit, day));
      if (dayHabits.length && dayHabits.every(({habit}) => records[habit.id])) fullyCompletedDays++;
      for (const entry of dayHabits) {
        if (!records[entry.habit.id]) continue;
        entry.completed++;
        if (!isScheduled(entry.habit, day)) entry.scheduled++;
      }
    }
    return {
      elapsedDays: days,
      scheduledCheckins: habitSummary.reduce((total, item) => total + item.scheduled, 0),
      completedCheckins: habitSummary.reduce((total, item) => total + item.completed, 0),
      fullyCompletedDays,
      habits: habitSummary.filter((item) => item.scheduled)
    };
  }

  function summaries(task, today) {
    const firstDay = startDay(task);
    const lastClosedDay = [endDay(task), previousDay(today)].sort()[0];
    const lastWeekStart = dayFromNumber(dayNumber(today) - 7);
    const last7Days = elapsedSummary(task, [firstDay, lastWeekStart].sort()[1], lastClosedDay);
    const cycle = elapsedSummary(task, firstDay, lastClosedDay);
    let missedStreakDays = 0;
    for (let number = dayNumber(lastClosedDay); number >= dayNumber(firstDay); number--) {
      const day = dayFromNumber(number);
      if (!habitsOn(task, day).length || Object.keys(dayRecords(task, day)).length) break;
      missedStreakDays++;
    }
    return {last7Days, cycle, missedStreakDays};
  }

  function offlineSuggestion(stats) {
    const week = stats.last7Days;
    if (!week.scheduledCheckins) return "积累几个已结束的打卡日后，这里会显示按实际记录生成的建议。";
    if (stats.missedStreakDays >= 2) {
      return "最近连续 " + stats.missedStreakDays + " 个打卡日没有记录。下次先选一项最容易开始的事完成。";
    }
    const weakest = week.habits.reduce((lowest, item) =>
      item.completed / item.scheduled < lowest.completed / lowest.scheduled ? item : lowest);
    if (weakest.completed < weakest.scheduled) {
      return "近 7 天，「" + weakest.habit.title + "」完成了 " + weakest.completed + "/" + weakest.scheduled
        + " 次。可以给这项安排一个固定时段，下一次先完成这一项。";
    }
    return "近 7 天安排的 " + week.scheduledCheckins + " 次打卡都已完成。继续沿用当前的安排。";
  }

  function countdown(task) {
    if (task.completedAt !== null) return "已完成";
    const remaining = taskDueAt(task) - Date.now();
    if (remaining <= 0) return "已到期";
    const minutes = Math.ceil(remaining / 60000);
    if (minutes >= 1440) return "剩余 " + Math.floor(minutes / 1440) + " 天";
    if (minutes >= 60) return "剩余 " + Math.floor(minutes / 60) + " 小时";
    return "剩余 " + minutes + " 分钟";
  }

  function checkControl(task, habit, day) {
    const record = dayRecords(task, day)[habit.id];
    const today = day === localDate();
    const text = record === "late" ? "已补打卡" : record ? "已打卡" : today ? "打卡" : "补打卡";
    const control = button(text, "long-check-button", () => updateCheckIn(task, habit, day));
    control.setAttribute("aria-label", text + " · " + habit.title);
    control.setAttribute("aria-pressed", String(Boolean(record)));
    control.dataset.checkKey = task.id + ":" + habit.id + ":" + day;
    return control;
  }

  function dailyRows(task, day, yesterday = false) {
    const container = el("ul", "long-check-list");
    const records = dayRecords(task, day);
    for (const habit of habitsOn(task, day)) {
      const row = el("li", "long-check-row");
      row.append(el("span", "long-check-title", habit.title));
      const canEdit = task.completedAt === null && withinCycle(task, day)
        && (isScheduled(habit, day) || records[habit.id]);
      if (canEdit) {
        row.append(checkControl(task, habit, day));
      } else {
        const state = records[habit.id] === "late" ? "已补打卡"
          : records[habit.id] ? "已打卡" : yesterday ? "漏打卡" : "待完成";
        row.append(el("span", "long-check-state", state));
      }
      container.append(row);
    }
    return container;
  }

  function longCard(task, today) {
    const card = el("article", "long-card");
    const header = el("div", "long-card-heading");
    const title = button(task.title, "long-title-button", () => openLongTermDetails(task));
    title.setAttribute("aria-label", "查看长期任务：" + task.title);
    const edit = button("编辑", "long-card-edit", () => openTaskEditor(task));
    edit.setAttribute("aria-label", "编辑长期任务：" + task.title);
    header.append(title, edit);

    const remaining = countdown(task);
    const due = el("div", "long-card-dates");
    due.append(el("p", "task-date deadline-badge" + (remaining === "已到期" ? " late" : ""),
      "截止 · " + formatDue(task)),
      el("span", remaining === "已到期" ? "long-countdown overdue" : "long-countdown", remaining));
    card.append(header, due);
    const dueToday = habitsOn(task, today);
    const checked = dueToday.filter((habit) => dayRecords(task, today)[habit.id]).length;
    if (dueToday.length) {
      card.append(el("p", "long-today-count", "今日已打卡 " + checked + "/" + dueToday.length),
        dailyRows(task, today));
    } else if (withinCycle(task, today)) {
      card.append(button("设置每日打卡", "long-link-button", () => openLongTermDetails(task)));
    }
    return card;
  }

  function renderLongTerm(allTasks) {
    const section = document.getElementById("long-term");
    if (!section) return;
    const focusedKey = document.activeElement && document.activeElement.dataset.checkKey;
    const active = allTasks.filter((task) => task.kind === "long" && task.completedAt === null)
      .sort((first, second) => Number(Boolean(second.pinned)) - Number(Boolean(first.pinned))
        || taskDueAt(first) - taskDueAt(second) || first.createdAt - second.createdAt);
    const title = el("div", "long-section-heading");
    if (active.length) title.append(el("h2", "", "长期任务"));
    const add = button("＋ 新建长期任务", "long-link-button",
      () => openTaskEditor(null, {kind: "long"}));
    if (!active.length) add.classList.add("long-add-empty");
    title.append(add);
    const today = localDate();
    section.replaceChildren(title, ...active.map((task) => longCard(task, today)));
    if (detailDialog && detailDialog.open) {
      const task = allTasks.find((item) => item.id === detailId && item.kind === "long");
      if (task) renderDetail(task, today);
      else closeLongTermDetails();
    }
    if (focusedKey) {
      const focusScope = detailDialog && detailDialog.open ? detailDialog : section;
      const target = Array.from(focusScope.querySelectorAll("[data-check-key]"))
        .find((element) => element.dataset.checkKey === focusedKey);
      if (target) target.focus({preventScroll: true});
    }
  }

  function openLongTermDetails(taskOrId) {
    const id = typeof taskOrId === "string" ? taskOrId : taskOrId.id;
    const task = tasks.find((item) => item.id === id && item.kind === "long");
    if (!task) return false;
    if (!detailDialog) {
      detailDialog = el("dialog", "long-detail");
      detailDialog.setAttribute("aria-labelledby", "long-detail-title");
      document.body.append(detailDialog);
    }
    if (!detailDialog.open || detailId !== id) {
      detailDialog.replaceChildren();
      detailId = id;
      historyVisible = false;
      historyLimit = historyPage;
    }
    renderDetail(task, localDate());
    if (!detailDialog.open) detailDialog.showModal();
    return true;
  }

  function closeLongTermDetails() {
    if (!detailDialog || !detailDialog.open) return false;
    detailDialog.close();
    detailId = null;
    return true;
  }

  function pinTask(task) {
    saveTasks(tasks.map((item) => {
      if (item.id === task.id) return Object.assign({}, item, {pinned: !task.pinned});
      return item.pinned ? Object.assign({}, item, {pinned: false}) : item;
    }));
  }

  function habitSettings(task, today, draft) {
    const section = el("section", "long-detail-section");
    section.append(el("h3", "", "每日打卡设置"));
    const list = el("ul", "long-check-list");
    for (const habit of taskHabits(task).filter((item) => !item.retiredOn)) {
      const row = el("li", "long-check-row");
      const retire = button("停用", "long-link-button", () => {
        const next = taskHabits(task).map((item) =>
          item.id === habit.id ? Object.assign({}, item, {retiredOn: today}) : item);
        changeTask(task, {habits: next});
      });
      retire.setAttribute("aria-label", "停用打卡项：" + habit.title);
      row.append(el("span", "long-check-title", habit.title), retire);
      list.append(row);
    }
    const form = el("form", "long-habit-form");
    const input = el("input", "long-habit-title");
    input.type = "text";
    input.placeholder = "例如：整理 1 页错题";
    input.setAttribute("aria-label", "新打卡项名称");
    input.maxLength = 60;
    input.required = true;
    input.value = draft;
    const submit = el("button", "plain-button", "添加打卡项");
    submit.type = "submit";
    form.append(input, submit);
    input.addEventListener("input", () => input.setCustomValidity(""));
    form.addEventListener("submit", (event) => {
      event.preventDefault();
      const title = input.value.trim();
      if (!title || taskHabits(task).some((habit) => !habit.retiredOn && habit.title === title)) {
        input.setCustomValidity(title ? "已有同名打卡项。" : "请输入打卡项名称。");
        input.reportValidity();
        return;
      }
      input.value = "";
      const habits = taskHabits(task).concat({id: newId(), title, from: today});
      if (!changeTask(task, {habits})) input.value = title;
    });
    section.append(list, form);
    return section;
  }

  function metricText(label, summary) {
    return label + " · " + summary.completedCheckins + "/" + summary.scheduledCheckins
      + " 次打卡 · " + summary.fullyCompletedDays + " 天全部完成";
  }

  function historyRows(task, today) {
    const days = el("div", "long-history-days");
    const from = dayNumber(startDay(task));
    const latestRecord = Object.keys(task.checkins || {}).sort().pop();
    const cycleThrough = [today, endDay(task)].sort()[0];
    const through = dayNumber(latestRecord > cycleThrough ? latestRecord : cycleThrough);
    const first = Math.max(from, through - historyLimit + 1);
    for (let number = through; number >= first; number--) {
      const day = dayFromNumber(number);
      const recorded = dayRecords(task, day);
      const items = habitsOn(task, day);
      const entry = el("div", "long-history-day");
      entry.append(el("h4", "", dateLabel(day) + (day === today ? " · 今天" : "")));
      if (items.length) {
        const list = el("ul", "long-check-list");
        for (const item of items) {
          const label = recorded[item.id] === "late" ? "已补打卡" : recorded[item.id] ? "已打卡"
            : day === today ? "待完成" : "漏打卡";
          const row = el("li", "long-check-row");
          row.append(el("span", "long-check-title", item.title), el("span", "long-check-state", label));
          list.append(row);
        }
        entry.append(list);
      } else {
        entry.append(el("p", "long-muted", "当天无打卡项"));
      }
      days.append(entry);
    }
    if (!days.childElementCount) days.append(el("p", "long-muted", "暂无打卡记录"));
    if (first > from) {
      days.append(button("查看更多日期", "plain-button", () => {
        historyLimit += historyPage;
        renderDetail(task, today);
      }));
    }
    return days;
  }

  function requestAiSuggestion(task, stats) {
    if (!window.QingdanAI) return;
    const {habits, ...last7Days} = stats.last7Days;
    const cycle = Object.assign({}, stats.cycle);
    delete cycle.habits;
    const labels = habits.map((item, index) => ({
      label: "打卡项 " + (index + 1),
      scheduled: item.scheduled,
      completed: item.completed
    }));
    last7Days.habits = labels;
    const result = {pending: true, message: "等待 AI 分析结果…", habits: habits.map((item) => item.habit.title)};
    aiResults.set(task.id, result);
    renderDetail(task, localDate());
    window.QingdanAI.analyzeCheckins(
      {last7Days, cycle, missedStreakDays: stats.missedStreakDays},
      (error, suggestion) => {
        result.pending = false;
        result.message = error ? String(error.message || error) : suggestion;
        if (detailDialog.open && detailId === task.id) {
          const latest = tasks.find((item) => item.id === task.id);
          if (latest) renderDetail(latest, localDate());
        }
      });
  }

  function reviewSection(task, today) {
    const section = el("section", "long-detail-section");
    section.append(el("h3", "", "打卡回顾"));
    const stats = summaries(task, today);
    section.append(el("p", "long-summary", metricText("近 7 天", stats.last7Days)),
      el("p", "long-summary", metricText("整个周期", stats.cycle)),
      el("p", "long-advice", offlineSuggestion(stats)));
    if (window.QingdanAI && stats.last7Days.scheduledCheckins) {
      const ai = aiResults.get(task.id);
      const analyze = button("AI 分析", "plain-button", () => requestAiSuggestion(task, stats));
      analyze.disabled = Boolean(ai && ai.pending);
      section.append(analyze);
      if (ai) {
        const result = el("p", "long-advice long-ai-advice", ai.message);
        result.setAttribute("role", "status");
        section.append(result, el("p", "long-muted", ai.habits
          .map((name, index) => "打卡项 " + (index + 1) + "：" + name).join("；")));
      }
    }
    const toggle = button(historyVisible ? "收起逐日记录" : "查看逐日记录",
      "long-link-button long-history-toggle", () => {
        historyVisible = !historyVisible;
        renderDetail(task, today);
      });
    toggle.setAttribute("aria-expanded", String(historyVisible));
    section.append(toggle);
    if (historyVisible) section.append(historyRows(task, today));
    return section;
  }

  function renderDetail(task, today) {
    const scrollPosition = detailDialog.scrollTop;
    const oldInput = detailDialog.querySelector(".long-habit-title");
    const draft = oldInput ? oldInput.value : "";
    const frame = el("div", "long-detail-content");
    const heading = el("header", "long-detail-heading");
    const title = el("h2", "", task.title);
    title.id = "long-detail-title";
    const close = button("", "icon-button close", closeLongTermDetails);
    close.setAttribute("aria-label", "关闭长期任务");
    heading.append(title, close);
    frame.append(heading, el("p", "task-date deadline-badge",
      "截止 · " + formatDue(task) + " · " + countdown(task)));
    if (task.note) frame.append(el("p", "long-notes", task.note));

    const actions = el("div", "long-detail-actions");
    actions.append(button("编辑任务", "plain-button", () => {
      closeLongTermDetails();
      openTaskEditor(task, {kind: "long"});
    }));
    if (task.completedAt === null) {
      actions.append(button(task.pinned ? "取消置顶" : "置顶", "plain-button", () => pinTask(task)));
    }
    actions.append(button(task.completedAt === null ? "完成任务" : "恢复长期任务",
      "primary", () => toggleTask(task)));
    frame.append(actions);

    const yesterday = previousDay(today);
    if (habitsOn(task, today).length) {
      const day = el("section", "long-detail-section");
      day.append(el("h3", "", "今日打卡"), dailyRows(task, today));
      frame.append(day);
    }
    if (task.completedAt === null && withinCycle(task, yesterday) && habitsOn(task, yesterday).length) {
      const day = el("section", "long-detail-section");
      day.append(el("h3", "", "昨日打卡"), dailyRows(task, yesterday, true));
      frame.append(day);
    }
    frame.append(reviewSection(task, today));
    if (task.completedAt === null && withinCycle(task, today)) frame.append(habitSettings(task, today, draft));
    detailDialog.replaceChildren(frame);
    detailDialog.scrollTop = scrollPosition;
  }

  window.renderLongTerm = renderLongTerm;
  window.openLongTermDetails = openLongTermDetails;
  window.closeLongTermDetails = closeLongTermDetails;
})();
