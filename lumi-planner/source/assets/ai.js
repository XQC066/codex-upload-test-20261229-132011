(() => {
  "use strict";

  const defaultSettings = {endpoint: "https://api.deepseek.com", model: "deepseek-flash", hasKey: false};
  const defaultTranscription = {
    provider: "deepseek", endpoint: "https://api.deepseek.com/v1/tools/asr",
    model: "DeepSeek ASR", hasKey: false
  };
  const defaultCustomTranscription = {
    endpoint: "https://api.siliconflow.cn/v1/audio/transcriptions",
    model: "FunAudioLLM/SenseVoiceSmall", hasKey: false
  };
  const serviceTimeoutMs = 60_000;
  const screenshotStages = new Map([
    ["prepare", "正在处理截图"],
    ["connect", "正在连接 AI 服务"],
    ["waiting", "正在等待 AI 识别结果"],
    ["parse", "正在整理识别结果"]
  ]);
  const requests = new Map();
  let nextRequest = 0;

  function element(tag, text, className) {
    const node = document.createElement(tag);
    if (text) node.textContent = text;
    if (className) node.className = className;
    return node;
  }

  function action(label, className, handler) {
    const button = element("button", label, className);
    button.type = "button";
    if (handler) button.addEventListener("click", handler);
    return button;
  }

  function sheet(title) {
    const dialog = element("dialog", "", "ai-dialog");
    dialog.setAttribute("aria-label", title);
    const heading = element("div", "", "ai-heading");
    const close = action("", "icon-button close", () => dialog.close());
    close.setAttribute("aria-label", "关闭");
    heading.append(element("h2", title), close);
    const body = element("div", "", "ai-body");
    const error = element("p", "", "ai-error");
    error.hidden = true;
    error.setAttribute("role", "alert");
    const actions = element("div", "", "ai-actions");
    const footer = element("div", "", "ai-footer");
    footer.append(error, actions);
    dialog.append(heading, body, footer);
    dialog.addEventListener("close", () => dialog.remove());
    document.body.append(dialog);
    dialog.showModal();
    return {dialog, body, error, actions};
  }

  function showError(view, message) {
    view.error.textContent = message || "";
    view.error.hidden = !message;
  }

  function configuration(method = "configuration", fallback = defaultSettings) {
    try {
      return JSON.parse(window.TodoAI[method]());
    } catch {
      return fallback;
    }
  }

  function transcriptionConfiguration() {
    return configuration("transcriptionConfiguration", defaultTranscription);
  }

  function request(method, args = [], {timeoutMessage, timeoutMs = serviceTimeoutMs, onProgress} = {}) {
    nextRequest += 1;
    const id = String(nextRequest);
    const promise = new Promise((resolve, reject) => {
      if (!window.TodoAI) {
        reject(new Error("请在安卓应用里使用此功能。"));
        return;
      }
      const timer = timeoutMessage && setTimeout(() => {
        cancelRequest(id, new Error(timeoutMessage()));
      }, timeoutMs);
      requests.set(id, {resolve, reject, timer, onProgress});
      try {
        window.TodoAI[method](id, ...args);
      } catch {
        receive(id, false, "无法打开安卓 AI 功能，请重新打开应用后重试。");
      }
    });
    return {promise, cancel: () => cancelRequest(id, new Error("已取消请求。"), true)};
  }

  function takeRequest(id) {
    const key = String(id);
    const pending = requests.get(key);
    if (!pending) return null;
    requests.delete(key);
    clearTimeout(pending.timer);
    return pending;
  }

  function cancelRequest(id, error, canceled = false) {
    const pending = takeRequest(id);
    if (!pending) return;
    try {
      if (window.TodoAI?.cancelRequest) window.TodoAI.cancelRequest(id);
    } catch {
      // The dialog still releases its request if the Android activity has closed.
    }
    if (canceled) error.name = "AbortError";
    pending.reject(error);
  }

  function receive(id, successful, result) {
    const pending = takeRequest(id);
    if (!pending) return;
    if (successful) pending.resolve(result);
    else pending.reject(new Error(result));
  }

  function progress(id, stage) {
    requests.get(String(id))?.onProgress?.(stage);
  }

  function labeledField(labelText, input) {
    const label = element("label", "", "ai-field");
    label.append(element("span", labelText), input);
    return label;
  }

  function inputType(type, value = "") {
    const input = element("input");
    input.type = type;
    input.value = value;
    return input;
  }

  function settingsSheet({title, settings, defaults, restoreLabel, description, saveMethod, clearMethod}) {
    const view = sheet(title);
    const endpoint = inputType("url", settings.endpoint);
    endpoint.maxLength = 500;
    endpoint.autocapitalize = "off";
    endpoint.spellcheck = false;
    const model = inputType("text", settings.model);
    model.maxLength = 150;
    model.autocapitalize = "off";
    model.spellcheck = false;
    const key = inputType("password");
    key.autocomplete = "new-password";
    key.maxLength = 512;
    key.placeholder = settings.hasKey ? "已加密保存，留空则沿用" : "填写服务商发给你的 Key";
    const restore = action(restoreLabel, "plain-button", () => {
      endpoint.value = defaults.endpoint;
      model.value = defaults.model;
      showError(view, "");
    });
    const clearKey = action("清除 Key", "danger", () => {
      try {
        if (!window.TodoAI?.[clearMethod]()) throw new Error();
        key.value = "";
        key.placeholder = "填写服务商发给你的 Key";
        clearKey.disabled = true;
        showError(view, "");
      } catch {
        showError(view, "清除 Key 失败，请重试。");
      }
    });
    clearKey.disabled = !settings.hasKey;
    view.body.append(
      element("p", description, "ai-muted"),
      labeledField("API 地址", endpoint), labeledField("模型", model), labeledField("API Key", key), restore
    );
    view.actions.append(clearKey, action("保存设置", "primary", () => {
      if (!window.TodoAI) return showError(view, "请在安卓应用中保存 AI 设置。");
      try {
        const error = window.TodoAI[saveMethod](endpoint.value, model.value, key.value);
        if (error) return showError(view, error);
        key.value = "";
        view.dialog.close();
      } catch {
        showError(view, "无法保存 AI 设置，请重试。");
      }
    }));
    view.dialog.addEventListener("close", () => { key.value = ""; }, {once: true});
  }

  function openSettings() {
    settingsSheet({
      title: "AI 设置", settings: configuration(), defaults: defaultSettings,
      restoreLabel: "恢复 DeepSeek 默认值",
      description: "默认使用 DeepSeek。也可以填写支持 Chat Completions 的服务。截图录入还需要模型支持图片。",
      saveMethod: "saveConfiguration", clearMethod: "clearKey"
    });
  }

  function openCustomTranscriptionSettings() {
    const settings = transcriptionConfiguration();
    settingsSheet({
      title: "自定义语音转写",
      settings: {
        endpoint: settings.customEndpoint || defaultCustomTranscription.endpoint,
        model: settings.customModel || defaultCustomTranscription.model,
        hasKey: settings.customHasKey === true
      },
      defaults: defaultCustomTranscription,
      restoreLabel: "恢复硅基流动默认值",
      description: "填写支持语音转写的完整接口地址、模型和该服务的 API Key。",
      saveMethod: "saveTranscriptionConfiguration", clearMethod: "clearTranscriptionKey"
    });
  }

  function openTranscriptionSettings() {
    const view = sheet("语音转写设置");
    const provider = element("select");
    for (const [value, label] of [["deepseek", "DeepSeek 官方"], ["custom", "自定义服务"]]) {
      const option = element("option", label);
      option.value = value;
      provider.append(option);
    }
    provider.value = transcriptionConfiguration().provider === "custom" ? "custom" : "deepseek";
    const description = element("p", "", "ai-muted");
    const configure = action("配置自定义服务", "plain-button", openCustomTranscriptionSettings);
    function describe() {
      const custom = provider.value === "custom";
      configure.hidden = !custom;
      description.textContent = custom ? "转写使用单独配置的服务，日程草案由「AI 设置」里的服务整理。"
        : "转写沿用「AI 设置」里保存的官方 DeepSeek API Key，长录音会自动分段。";
    }
    provider.addEventListener("change", describe);
    describe();
    view.body.append(labeledField("转写服务", provider), description, configure);
    view.actions.append(action("保存设置", "primary", () => {
      try {
        const error = window.TodoAI.setTranscriptionProvider(provider.value);
        if (error) return showError(view, error);
        view.dialog.close();
      } catch {
        showError(view, "无法保存转写服务，请在安卓应用中重试。");
      }
    }));
  }

  function requireSettings() {
    if (!window.TodoAI) {
      const view = sheet("AI 功能");
      view.body.append(element("p", "请在安卓应用里使用此功能。", "ai-muted"));
      view.actions.append(action("关闭", "primary", () => view.dialog.close()));
      return false;
    }
    if (configuration().hasKey) return true;
    openSettings();
    return false;
  }

  function serviceHost(settings = configuration()) {
    try {
      return new URL(settings.endpoint).hostname;
    } catch {
      return "已配置的服务商";
    }
  }

  async function pickPreview(view, preview, upload) {
    showError(view, "");
    upload.disabled = true;
    try {
      const image = await request("pickScreenshot").promise;
      if (!view.dialog.open) return;
      if (!image || !image.preview) {
        if (preview.hidden) view.dialog.close();
        upload.disabled = preview.hidden;
        return;
      }
      preview.src = image.preview;
      preview.hidden = false;
      upload.disabled = false;
    } catch (error) {
      if (!view.dialog.open) return;
      showError(view, error.message);
      upload.disabled = preview.hidden;
    }
  }

  function importScreenshot() {
    if (!requireSettings()) return;
    const view = sheet("从截图导入");
    const description = element("p", "仅在你点击「识别截图」后，这张图片才会发送到 " + serviceHost() + "。", "ai-muted");
    const preview = element("img", "", "ai-preview");
    preview.alt = "所选任务截图预览";
    preview.hidden = true;
    const activity = element("div", "", "ai-activity");
    activity.hidden = true;
    const stageLabel = element("span", "", "ai-stage");
    stageLabel.setAttribute("role", "status");
    const timeLabel = element("span", "", "ai-elapsed");
    timeLabel.setAttribute("aria-hidden", "true");
    activity.append(stageLabel, timeLabel);
    let activeRequest = null;
    const upload = action("识别截图", "primary");
    const picker = action("选择图片", "plain-button", () => pickPreview(view, preview, upload));
    const cancel = action("取消识别", "plain-button", () => activeRequest?.cancel());
    cancel.hidden = true;
    view.body.append(description, activity, preview);
    view.actions.append(picker, cancel, upload);
    upload.addEventListener("click", async () => {
      showError(view, "");
      picker.hidden = true;
      cancel.hidden = false;
      upload.disabled = true;
      upload.textContent = "正在识别…";
      const startedAt = Date.now();
      let currentStage = "prepare";
      function setStage(stage) {
        if (!screenshotStages.has(stage)) return;
        currentStage = stage;
        stageLabel.textContent = screenshotStages.get(stage);
      }
      function updateElapsed() {
        const elapsed = Math.max(0, Math.floor((Date.now() - startedAt) / 1000));
        timeLabel.textContent = "已用 " + elapsed + " 秒";
      }
      activity.hidden = false;
      setStage(currentStage);
      updateElapsed();
      const tick = setInterval(updateElapsed, 1000);
      activeRequest = request("extractScreenshot", [], {
        onProgress: setStage,
        timeoutMessage: () => currentStage === "prepare"
          ? "图片处理超过 60 秒，请裁剪截图或改选较小的图片后重试。"
          : "60 秒内未收到识别结果，请检查网络或裁剪截图后重试。"
      });
      try {
        const result = await activeRequest.promise;
        if (!view.dialog.open) return;
        const drafts = readDrafts(result);
        if (!drafts.length) throw new Error("截图里没找到可录入的任务，可以换一张试试。");
        view.dialog.close();
        reviewDrafts(drafts);
      } catch (error) {
        if (view.dialog.open && error.name !== "AbortError") showError(view, error.message);
      } finally {
        clearInterval(tick);
        activeRequest = null;
        activity.hidden = true;
        picker.hidden = false;
        cancel.hidden = true;
        upload.disabled = false;
        upload.textContent = "识别截图";
      }
    });
    view.dialog.addEventListener("close", () => {
      activeRequest?.cancel();
      window.TodoAI.discardScreenshot();
    }, {once: true});
    pickPreview(view, preview, upload);
  }

  function audioStatus() {
    try {
      return JSON.parse(window.TodoAudio.status());
    } catch {
      return {state: "unavailable", error: "请在安卓应用中使用录音录入。"};
    }
  }

  function audioDuration(milliseconds) {
    if (!Number.isFinite(milliseconds) || milliseconds <= 0) return "";
    const seconds = Math.floor(milliseconds / 1000);
    return Math.floor(seconds / 60) + ":" + String(seconds % 60).padStart(2, "0");
  }

  function importAudio() {
    const view = sheet("录音录入");
    const description = element("p", "", "ai-muted");
    const status = element("p", "", "ai-activity");
    status.setAttribute("role", "status");
    const duration = element("span", "", "ai-elapsed");
    const controls = element("div", "", "ai-audio-controls");
    const start = action("开始录音", "plain-button", () => command("startRecording"));
    const stop = action("停止录音", "plain-button", () => command("stopRecording"));
    const pick = action("选择音频", "plain-button", () => command("pickAudio"));
    const remove = action("删除音频", "danger", () => command("discardAudio"));
    const transcriptionSettings = action("语音转写设置", "plain-button", openTranscriptionSettings);
    const textSettings = action("AI 设置", "plain-button", openSettings);
    const settings = element("div", "", "ai-audio-controls");
    settings.append(transcriptionSettings, textSettings);
    controls.append(start, stop, pick, remove);
    status.append(duration);
    view.body.append(description, status, controls, settings);
    const cancel = action("取消识别", "plain-button", () => activeRequest?.cancel());
    const recognize = action("识别音频", "primary", analyze);
    view.actions.append(cancel, recognize);

    let activeRequest = null;
    let phase = "";
    let lastCaptureError = "";
    const label = element("span");
    status.prepend(label);

    function refresh() {
      const {state, name, durationMs, error} = audioStatus();
      const transcriber = transcriptionConfiguration();
      const analyzer = configuration();
      const ready = state === "ready";
      const recording = state === "recording";
      const busy = state === "starting" || state === "importing";
      const unavailable = state === "unavailable";
      const captureError = error || "";
      if (captureError !== lastCaptureError) {
        lastCaptureError = captureError;
        if (captureError) showError(view, captureError);
      }
      const deepSeek = transcriber.provider !== "custom";
      const privacy = deepSeek
        ? "点击「识别音频」后，DeepSeek 会转写音频并生成日程草案。"
          + (transcriber.hasKey ? "" : " 请先在「AI 设置」里配置官方 DeepSeek API Key。")
        : "点击「识别音频」后，音频会发往 " + serviceHost(transcriber)
          + " 转写，转写文本会发往 " + serviceHost(analyzer) + " 生成草案。";
      if (description.textContent !== privacy) description.textContent = privacy;
      const stateLabel = phase || ({
        unavailable: "录音录入不可用",
        starting: "正在打开麦克风…", recording: "正在录音，最长 15 分钟",
        importing: "正在读取音频…", ready: name || "音频已就绪",
        empty: "开始录音，或选择已有的音频文件（最多 20 MB）"
      })[state] || "准备音频";
      if (label.textContent !== stateLabel) label.textContent = stateLabel;
      duration.hidden = Boolean(activeRequest) || !(ready || recording);
      const elapsed = audioDuration(durationMs);
      if (duration.textContent !== elapsed) duration.textContent = elapsed;
      start.hidden = recording;
      stop.hidden = !recording;
      start.disabled = pick.disabled = unavailable || busy || Boolean(activeRequest);
      pick.hidden = recording;
      remove.hidden = !ready;
      remove.disabled = Boolean(activeRequest);
      transcriptionSettings.hidden = transcriber.hasKey;
      textSettings.hidden = analyzer.hasKey && (!deepSeek || transcriber.hasKey);
      settings.hidden = recording || Boolean(activeRequest) || unavailable
        || (transcriber.hasKey && analyzer.hasKey);
      recognize.disabled = !ready || !transcriber.hasKey || !analyzer.hasKey || Boolean(activeRequest);
      cancel.hidden = !activeRequest;
    }

    function command(method) {
      showError(view, "");
      try {
        window.TodoAudio[method]();
        refresh();
      } catch {
        showError(view, "无法操作本机音频，请重试。");
      }
    }

    async function analyze() {
      showError(view, "");
      phase = "正在准备音频…";
      activeRequest = request("extractAudio", [], {
        timeoutMs: 610_000,
        timeoutMessage: () => "语音识别超时。音频仍保存在本机，可以重试。",
        onProgress: (stage) => {
          if (stage === "prepare") phase = "正在准备音频…";
          if (stage === "transcribe") phase = "正在上传并转写音频…";
          const segment = /^transcribe:(\d+)$/.exec(stage);
          if (segment) phase = "正在转写第 " + segment[1] + " 段音频…";
          if (stage === "extract") phase = "正在从转写文本提取日程…";
          refresh();
        }
      });
      refresh();
      try {
        const result = await activeRequest.promise;
        if (!view.dialog.open) return;
        const drafts = readDrafts(result, "录音");
        if (!drafts.length) throw new Error("音频中没有找到明确的待办或日程，可以换一段试试。");
        view.dialog.close();
        reviewDrafts(drafts, "录音");
      } catch (error) {
        if (view.dialog.open && error.name !== "AbortError") showError(view, error.message);
      } finally {
        activeRequest = null;
        phase = "";
        if (view.dialog.open) refresh();
      }
    }

    refresh();
    const timer = setInterval(refresh, 500);
    view.dialog.addEventListener("close", () => {
      clearInterval(timer);
      activeRequest?.cancel();
      if (["starting", "recording"].includes(audioStatus().state)) window.TodoAudio.stopRecording();
    }, {once: true});
  }

  function dateText(value) {
    const text = typeof value === "string" ? value.trim() : "";
    if (!/^(19\d\d|[2-9]\d{3})-\d\d-\d\d$/.test(text)) return "";
    const date = new Date(text + "T12:00:00");
    if (!Number.isFinite(date.getTime())) return "";
    return localDateText(date) === text ? text : "";
  }

  function timeText(value) {
    return typeof value === "string" && /^(?:[01]\d|2[0-3]):[0-5]\d$/.test(value.trim())
      ? value.trim() : "";
  }

  function cleanText(value, size) {
    return typeof value === "string" ? value.trim().slice(0, size) : "";
  }

  function readDrafts(response, source = "截图") {
    let parsed;
    try {
      const text = response.trim().replace(/^```(?:json)?\s*/i, "").replace(/\s*```$/, "");
      parsed = JSON.parse(text);
    } catch {
      throw new Error("这次没能生成可编辑的任务草案，请重新识别。");
    }
    const items = Array.isArray(parsed) ? parsed : parsed && parsed.tasks;
    if (!Array.isArray(items)) throw new Error("这次没能生成可编辑的任务草案，请重新识别。");
    return items.slice(0, 20).filter((raw) => raw && cleanText(raw.title, 100)).map((raw) => {
      const modelDate = dateText(raw.dueDate);
      const modelTime = timeText(raw.dueTime);
      const evidence = cleanText(raw.deadlineText, 100);
      const uncertain = raw.needsConfirmation === true
        || Boolean(raw.dueDate && !modelDate)
        || Boolean(raw.dueTime && (!modelTime || !modelDate))
        || Boolean(evidence && !modelDate);
      const dueDate = !uncertain && evidence ? modelDate : "";
      const eventEvidence = source === "录音" ? cleanText(raw.eventText, 100) : "";
      const eventDate = dateText(raw.eventDate);
      const eventTime = timeText(raw.eventTime);
      const eventUncertain = Boolean(eventEvidence)
        && (raw.eventNeedsConfirmation === true || !eventDate || Boolean(raw.eventTime && !eventTime));
      return {
        title: cleanText(raw.title, 100),
        note: cleanText(raw.note, 1000),
        dueDate,
        dueTime: dueDate ? modelTime || "12:00" : "",
        evidence,
        uncertain: uncertain || Boolean(modelDate && !evidence),
        eventEvidence, eventUncertain,
        planDate: eventEvidence && !eventUncertain ? eventDate : "",
        planTime: eventEvidence && !eventUncertain ? eventTime : ""
      };
    });
  }

  function localDateText(date) {
    return [date.getFullYear(), date.getMonth() + 1, date.getDate()].map((number) =>
      String(number).padStart(2, "0")).join("-");
  }

  function localClockText(date) {
    return [date.getHours(), date.getMinutes()].map((number) => String(number).padStart(2, "0")).join(":");
  }

  function draftCard(draft, source) {
    const card = element("section", "", "ai-card");
    const selected = inputType("checkbox");
    selected.checked = true;
    const options = element("fieldset", "", "ai-draft-fields");
    const kind = element("select");
    for (const [value, label] of [["ordinary", "普通待办"], ["long", "长期任务"]]) {
      const option = element("option", label);
      option.value = value;
      kind.append(option);
    }
    const title = inputType("text", draft.title);
    title.maxLength = 100;
    title.required = true;
    const note = element("textarea");
    note.rows = 2;
    note.maxLength = 1000;
    note.value = draft.note;
    const dueDate = inputType("date", draft.dueDate);
    const dueTime = inputType("time", draft.dueTime);
    const planDate = inputType("date", draft.planDate);
    const planTime = inputType("time", draft.planTime);
    const reminderAt = inputType("datetime-local");
    const alarmEnabled = inputType("checkbox");
    alarmEnabled.checked = true;
    const alarmCheck = element("label", "", "ai-check");
    alarmCheck.append(alarmEnabled, element("span", "开启到期前响铃"));
    const replacement = labeledField("请选择新的响铃时间", reminderAt);
    const alarmControls = element("div", "", "ai-alarm-controls");
    alarmControls.append(alarmCheck, replacement);
    const status = element("p", "", "ai-field-note");
    status.hidden = true;
    options.append(labeledField("事项名称", title), labeledField("事项类型", kind), labeledField("备注", note));
    if (draft.evidence || draft.uncertain) {
      options.append(element("p", draft.uncertain
        ? "请确认截止时间" + (draft.evidence ? " · " + draft.evidence : "")
        : source + "原文 · " + draft.evidence, "ai-field-note"));
    }
    if (draft.eventEvidence) {
      options.append(element("p", (draft.eventUncertain ? "请确认日程时间" : "日程原文")
        + " · " + draft.eventEvidence, "ai-field-note"));
    }

    const dates = element("div", "", "ai-date-grid");
    const dueLabel = labeledField("截止日期", dueDate);
    const planDateLabel = labeledField("计划日期", planDate);
    const planTimeLabel = labeledField("计划时刻", planTime);
    dates.append(dueLabel, labeledField("截止时刻", dueTime), planDateLabel, planTimeLabel);
    options.append(dates, alarmControls);

    const include = element("label", "", "ai-check ai-include");
    const label = element("span", "保存 · " + draft.title);
    include.append(selected, label);
    card.append(include, options, status);

    function update() {
      const isLong = kind.value === "long";
      options.disabled = !selected.checked;
      dueDate.required = isLong;
      dueLabel.firstChild.textContent = isLong ? "截止日期（必填）" : "截止日期";
      dueTime.disabled = !dueDate.value;
      planDate.disabled = isLong;
      planTime.disabled = isLong || !planDate.value;
      planDateLabel.hidden = isLong;
      planTimeLabel.hidden = isLong;
      const deadline = dueDate.value ? new Date(dueDate.value + "T" + (dueTime.value || "12:00")) : null;
      alarmControls.hidden = !deadline;
      const now = new Date();
      const defaultAlarm = deadline && new Date(deadline);
      if (defaultAlarm) {
        defaultAlarm.setDate(defaultAlarm.getDate() - 1);
        defaultAlarm.setHours(12, 0, 0, 0);
      }
      const shouldReplace = Boolean(defaultAlarm && alarmEnabled.checked && defaultAlarm <= now && deadline > now);
      reminderAt.required = shouldReplace;
      reminderAt.disabled = !shouldReplace;
      replacement.hidden = !shouldReplace;
      if (shouldReplace) {
        const minuteAhead = new Date(now.getTime() + 60_000);
        const minuteBefore = new Date(deadline.getTime() - 60_000);
        reminderAt.min = localDateText(minuteAhead) + "T" + localClockText(minuteAhead);
        reminderAt.max = localDateText(minuteBefore) + "T" + localClockText(minuteBefore);
      } else {
        reminderAt.value = "";
      }
      status.textContent = shouldReplace ? "默认响铃时间已过。请选择新的时间，或关闭这项任务的响铃。" : "";
      status.hidden = !status.textContent || !selected.checked;
    }

    selected.addEventListener("change", update);
    kind.addEventListener("change", () => {
      alarmEnabled.checked = kind.value === "ordinary";
      reminderAt.value = "";
      update();
    });
    dueDate.addEventListener("change", () => {
      if (dueDate.value && !dueTime.value) dueTime.value = "12:00";
      if (!dueDate.value) dueTime.value = "";
      update();
    });
    dueTime.addEventListener("change", update);
    planDate.addEventListener("change", () => {
      if (!planDate.value) planTime.value = "";
      update();
    });
    alarmEnabled.addEventListener("change", update);
    title.addEventListener("input", () => { label.textContent = "保存 · " + (title.value.trim() || "未命名事项"); });
    for (const date of [dueDate, planDate]) {
      date.min = "1900-01-01";
      date.max = "9999-12-31";
    }
    update();

    function read() {
      if (!selected.checked) return null;
      update();
      for (const field of [title, dueDate, dueTime, planDate, planTime, reminderAt]) {
        if (!field.reportValidity()) return false;
      }
      if (!title.value.trim()) {
        title.focus();
        return false;
      }
      return {
        kind: kind.value, title: title.value.trim(), note: note.value.trim(), dueDate: dueDate.value,
        dueTime: dueDate.value ? dueTime.value || "12:00" : "",
        planDate: planDate.disabled ? "" : planDate.value,
        planTime: planTime.disabled ? "" : planTime.value, alarmEnabled: alarmEnabled.checked,
        reminderAt: reminderAt.disabled ? "" : reminderAt.value
      };
    }

    return {card, read};
  }

  function reviewDrafts(drafts, source = "截图") {
    const view = sheet("确认任务草案");
    view.body.append(element("p", "核对" + source + "提取的事项和时间，再勾选保存。", "ai-muted"));
    const cards = drafts.map((draft) => draftCard(draft, source));
    view.body.append(...cards.map(({card}) => card));
    const save = action("保存勾选事项", "primary", async () => {
      showError(view, "");
      const selected = [];
      for (const {read} of cards) {
        const draft = read();
        if (draft === false) return showError(view, "请检查选中草案的名称、截止时间和响铃时间。");
        if (draft) selected.push(draft);
      }
      if (selected.length === 0) return showError(view, "请勾选至少一项要保存的事项。");
      save.disabled = true;
      try {
        if (typeof window.saveImportedDrafts !== "function") throw new Error();
        const result = await window.saveImportedDrafts(selected);
        if (result === true) view.dialog.close();
        else showError(view, typeof result === "string" ? result : "保存失败，请重试。");
      } catch {
        showError(view, "保存失败，请重试。");
      } finally {
        save.disabled = false;
      }
    });
    view.actions.append(action("取消", "plain-button", () => view.dialog.close()), save);
  }

  function analyzeCheckins(statistics, callback) {
    if (!requireSettings()) return callback(new Error("请先完成 AI 设置。"), null);
    const view = sheet("AI 分析打卡");
    view.body.append(element("p", "确认后，将打卡次数和匿名打卡项编号发送到 " + serviceHost() + "。", "ai-muted"));
    let finished = false;
    let activeRequest = null;
    view.dialog.addEventListener("close", () => {
      activeRequest?.cancel();
      if (!finished) callback(null, null);
    }, {once: true});
    const cancel = action("取消", "plain-button", () => view.dialog.close());
    const analyze = action("生成建议", "primary", async () => {
      analyze.disabled = true;
      analyze.textContent = "正在分析…";
      showError(view, "");
      try {
        activeRequest = request("analyzeCheckins", [JSON.stringify(statistics)], {
          timeoutMessage: () => "60 秒内未收到 AI 建议，请检查网络后重试。"
        });
        const result = await activeRequest.promise;
        if (!view.dialog.open) return;
        const suggestion = cleanText(result, 320);
        if (!suggestion) throw new Error("AI 没有返回建议，请稍后重试。");
        finished = true;
        view.dialog.close();
        callback(null, suggestion);
      } catch (error) {
        if (view.dialog.open) showError(view, error.message);
      } finally {
        activeRequest = null;
        analyze.disabled = false;
        analyze.textContent = "生成建议";
      }
    });
    view.actions.append(cancel, analyze);
  }

  function closeDialog() {
    const open = document.querySelectorAll(".ai-dialog[open]");
    if (!open.length) return false;
    open[open.length - 1].close();
    return true;
  }

  window.QingdanAI = {
    openSettings, openTranscriptionSettings, importScreenshot, importAudio,
    analyzeCheckins, receive, progress, closeDialog
  };
})();
