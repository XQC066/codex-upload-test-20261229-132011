(() => {
  "use strict";

  const key = "qingdan.settings.appearance.v1";
  const defaults = {theme: "system", fontSize: "normal", fontFace: "system"};
  const themes = [["system", "跟随系统"], ["light", "浅色"], ["dark", "深色"]];
  const sizes = [["normal", "标准"], ["large", "大"], ["extra-large", "特大"]];
  const fonts = [["system", "系统默认"], ["sans", "黑体"], ["serif", "宋体"]];
  const releases = [
    ["2.3.1", "录音默认用 DeepSeek 转写并整理日程，沿用官方 API Key，上传前自动转换格式和分段。"],
    ["2.3.0", "新增录音录入。可在应用内录音或选取音频文件，联网转写后生成可编辑的日程草案。"],
    ["2.2.7", "长期任务默认关闭单次通知和持续响铃，首页卡片新增醒目的编辑按钮。"],
    ["2.2.6", "每个事项可单独设置单次通知提前几小时，支持小数，默认 2 小时。"],
    ["2.2.5", "单次通知自动安排在计划完成或持续响铃前 2 小时。未安排计划的待办按截止距离显示红、橙、黄三色。"],
    ["2.2.4", "移除事项编辑页的「重要」和「紧急」选项，以及卡片上的对应标签。"],
    ["2.2.3", "桌面图标换成 Lumi 手持铅笔的半身像，搭配珍珠白与淡紫背景。"],
    ["2.2.2", "启用 Lumi 名称，提供两种应用名称，界面均为中文。"],
    ["2.2.1", "应用更名为「Gippy日程」。"],
    ["2.2.0", "更新为银白龙角 Q 版主题，新增浅色与深色紫调界面。首页插画和桌面图标采用手持铅笔与待办本的角色。"],
    ["2.1.2", "设置新增「关于」和「更新日志」，可查看当前版本和历次改动。"],
    ["2.1.1", "新增四步首次使用引导，支持轻点屏幕继续、跳过和从设置重看。"],
    ["2.1.0", "新增每日 07:00 待办摘要、计划排序和截止时间高亮。设置页集中管理提醒、已完成、AI 和外观，完成提示可确认或撤销。"],
    ["2.0.1", "修复截图识别请求在上传前失败的问题，加入进度、超时、取消和原图重试。"],
    ["2.0.0", "新增长期任务与每日打卡、计划日期与拖动排序、轻重缓急标签、通知与闹钟，以及 AI 截图草案和打卡分析。"],
    ["1.0.0", "第一个安卓版本，支持离线添加、编辑、完成待办，以及查看今天、全部和已完成事项。"]
  ];
  const systemTheme = window.matchMedia("(prefers-color-scheme: dark)");
  const root = document.documentElement;
  let preferences = readPreferences();
  let dialog;

  const appName = window.AppearanceBridge?.getAppName?.();
  if (appName) {
    document.title = appName;
    document.getElementById("app-title").textContent = appName;
  }

  function allowed(value, choices, fallback) {
    return choices.some(([name]) => name === value) ? value : fallback;
  }

  function readPreferences() {
    try {
      const data = JSON.parse(localStorage.getItem(key));
      return {
        theme: allowed(data?.theme, themes, defaults.theme),
        fontSize: allowed(data?.fontSize, sizes, defaults.fontSize),
        fontFace: allowed(data?.fontFace, fonts, defaults.fontFace)
      };
    } catch {
      return {...defaults};
    }
  }

  function apply() {
    const followsDark = window.AppearanceBridge?.isSystemDark?.() ?? systemTheme.matches;
    const dark = preferences.theme === "dark" || (preferences.theme === "system" && followsDark);
    root.dataset.theme = dark ? "dark" : "light";
    root.dataset.fontSize = preferences.fontSize;
    root.dataset.fontFace = preferences.fontFace;
    document.querySelector('meta[name="theme-color"]')?.setAttribute("content", dark ? "#191422" : "#f7f4fb");
    window.AppearanceBridge?.setDark?.(dark);
  }

  function element(name, text = "", className = "") {
    const node = document.createElement(name);
    if (text) node.textContent = text;
    if (className) node.className = className;
    return node;
  }

  function link(label, next) {
    const button = element("button", "", "settings-link");
    button.type = "button";
    const arrow = element("span", "›", "settings-arrow");
    arrow.setAttribute("aria-hidden", "true");
    button.append(element("span", label), arrow);
    button.addEventListener("click", () => {
      close();
      next();
    });
    return button;
  }

  function choice(label, field, choices, error) {
    const row = element("label", "", "settings-choice");
    const select = element("select");
    for (const [value, caption] of choices) {
      const option = element("option", caption);
      option.value = value;
      select.append(option);
    }
    select.value = preferences[field];
    select.addEventListener("change", () => {
      const next = {...preferences, [field]: select.value};
      try {
        localStorage.setItem(key, JSON.stringify(next));
        preferences = next;
        apply();
        error.hidden = true;
      } catch {
        select.value = preferences[field];
        error.textContent = "外观设置暂时无法保存，请重试。";
        error.hidden = false;
      }
    });
    row.append(element("span", label), select);
    return row;
  }

  function showSheet(label, body, detail = false) {
    const sheet = element("dialog", "", "settings-dialog");
    sheet.setAttribute("aria-labelledby", "settings-dialog-title");
    sheet.dataset.settingsPage = detail ? "detail" : "main";
    const title = element("h2", label);
    title.id = "settings-dialog-title";
    const dismiss = detail ? element("button", "返回设置", "plain-button")
      : element("button", "", "icon-button close");
    dismiss.type = "button";
    if (!detail) dismiss.setAttribute("aria-label", "关闭设置");
    dismiss.addEventListener("click", close);
    const heading = element("header", "", "settings-heading");
    heading.append(title, dismiss);
    sheet.append(heading, body);
    sheet.addEventListener("cancel", (event) => {
      event.preventDefault();
      close();
    });
    sheet.addEventListener("close", () => {
      if (dialog === sheet) dialog = undefined;
      sheet.remove();
    }, {once: true});
    document.body.append(sheet);
    dialog = sheet;
    sheet.showModal();
  }

  function openAbout() {
    const body = element("div", "", "settings-body settings-info");
    const version = window.AppearanceBridge?.getVersionName?.() || releases[0][0];
    const description = element("p", "在手机上安排待办、跟进长期任务和记录每日打卡。");
    const offline = element("p", "待办、打卡和本机提醒支持离线使用。使用 AI 截图录入或打卡分析时，需要联网调用你配置的 AI 服务。");
    const identity = element("div", "", "settings-about-heading");
    const label = element("div");
    label.append(element("h3", document.title), element("p", "当前版本 " + version, "settings-version"));
    const portrait = element("img", "", "about-mascot");
    portrait.src = "dragon-avatar.webp";
    portrait.alt = "";
    portrait.width = 256;
    portrait.height = 256;
    identity.append(portrait, label);
    body.append(identity, description, offline);
    showSheet("关于", body, true);
  }

  function openChangelog() {
    const body = element("div", "", "settings-body settings-info");
    for (const [version, description] of releases) {
      const release = element("section", "", "settings-release");
      release.append(element("h3", version), element("p", description));
      body.append(release);
    }
    showSheet("更新日志", body, true);
  }

  function open() {
    if (dialog?.open) return;
    const body = element("div", "", "settings-body");
    const links = element("div", "", "settings-list");
    links.append(
      link("已完成", () => window.openCompletedView()),
      link("提醒设置", () => window.showReminderSettings()),
      link("AI 设置", () => window.QingdanAI.openSettings()),
      link("语音转写设置", () => window.QingdanAI.openTranscriptionSettings()),
      link("使用引导", () => {
        window.showTodayFromDigest();
        window.QingdanTour.start();
      })
    );
    const appearance = element("section", "", "settings-appearance");
    const appearanceTitle = element("h3", "外观");
    appearanceTitle.id = "settings-appearance-title";
    appearance.setAttribute("aria-labelledby", appearanceTitle.id);
    const options = element("div", "", "settings-list");
    const error = element("p", "", "settings-error");
    error.setAttribute("role", "status");
    error.hidden = true;
    options.append(
      choice("主题", "theme", themes, error),
      choice("文字大小", "fontSize", sizes, error),
      choice("字体", "fontFace", fonts, error)
    );
    appearance.append(appearanceTitle, options, error);
    const information = element("div", "", "settings-list settings-information");
    information.append(link("关于", openAbout), link("更新日志", openChangelog));
    body.append(links, appearance, information);
    showSheet("设置", body);
  }

  function close() {
    if (!dialog?.open) return false;
    const showSettings = dialog.dataset.settingsPage === "detail";
    dialog.close();
    if (showSettings) open();
    return true;
  }

  if (systemTheme.addEventListener) systemTheme.addEventListener("change", apply);
  else systemTheme.addListener(apply);
  window.QingdanSettings = {open, close, apply};
  apply();
})();
