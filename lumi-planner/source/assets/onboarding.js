(() => {
  "use strict";

  const seenKey = "qingdan.onboarding.v1";
  const steps = [
    ["add-task", "添加事项", "从底部点「添加事项」。写下名称，就能保存。需要安排日期或设截止时间时，可以在编辑页填写。"],
    ["filters", "查看待办", "「今天」显示今天计划做或到期的事项。「全部待办」按计划时间排序，未安排的放在后面。"],
    ["open-settings", "设置提醒", "点右上角齿轮，再选「提醒设置」。开启通知和精确提醒权限，让早上 07:00 的摘要和事项闹钟按时提醒。"],
    ["ai-import", "用 AI 读取截图", "右上角齿轮 →「AI 设置」。使用默认的 DeepSeek，填入自己的 API Key 并保存。再点底部「截图录入」，选图并核对草案。"]
  ];
  let current = null;
  let seenThisSession = false;

  function element(tag, className, text = "") {
    const node = document.createElement(tag);
    node.className = className;
    node.textContent = text;
    return node;
  }

  function button(text, className, action) {
    const result = element("button", className, text);
    result.type = "button";
    result.addEventListener("click", action);
    return result;
  }

  function hasSeen() {
    try {
      return seenThisSession || localStorage.getItem(seenKey) === "seen";
    } catch {
      return seenThisSession;
    }
  }

  function close() {
    if (!current) return false;
    const {dialog, returnFocus} = current;
    seenThisSession = true;
    try {
      localStorage.setItem(seenKey, "seen");
    } catch {
      // A disabled local store can still remember the choice for this session.
    }
    current = null;
    window.removeEventListener("resize", position);
    window.removeEventListener("scroll", position);
    dialog.close();
    dialog.remove();
    if (returnFocus?.isConnected && returnFocus.getClientRects().length) {
      returnFocus.focus({preventScroll: true});
    }
    return true;
  }

  function position() {
    if (!current) return;
    const {dialog, highlight, panel, index} = current;
    const {width, height} = dialog.getBoundingClientRect();
    const target = document.getElementById(steps[index][0]);
    const bounds = target?.getBoundingClientRect();
    const closeEnough = bounds && bounds.width > 0 && bounds.height > 0
      && bounds.bottom > 0 && bounds.top < height;
    const gap = 12;
    highlight.hidden = !closeEnough;
    const panelHeight = panel.offsetHeight;
    let y = (height - panelHeight) / 2;
    let x = (width - panel.offsetWidth) / 2;
    if (closeEnough) {
      const left = Math.max(3, bounds.left - 4);
      const top = Math.max(3, bounds.top - 4);
      const right = Math.min(width - 3, bounds.right + 4);
      const bottom = Math.min(height - 3, bounds.bottom + 4);
      highlight.style.setProperty("left", left + "px");
      highlight.style.setProperty("top", top + "px");
      highlight.style.setProperty("width", (right - left) + "px");
      highlight.style.setProperty("height", (bottom - top) + "px");
      x = (left + right - panel.offsetWidth) / 2;
      if (bottom + gap + panelHeight <= height - gap) y = bottom + gap;
      else if (top - gap - panelHeight >= gap) y = top - gap - panelHeight;
      else y = bottom + gap > height - top ? gap : height - panelHeight - gap;
    }
    panel.style.setProperty("left", Math.max(gap, Math.min(width - panel.offsetWidth - gap, x)) + "px");
    panel.style.setProperty("top", Math.max(gap, Math.min(height - panelHeight - gap, y)) + "px");
  }

  function showStep(index) {
    const [target, title, description] = steps[index];
    current.index = index;
    current.counter.textContent = (index + 1) + " / " + steps.length;
    current.title.textContent = title;
    current.description.textContent = description;
    current.previous.disabled = index === 0;
    current.next.textContent = index === steps.length - 1 ? "完成引导" : "下一步";
    document.getElementById(target)?.scrollIntoView({block: "nearest", inline: "nearest"});
    position();
    current.next.focus({preventScroll: true});
  }

  function advance() {
    if (current.index + 1 === steps.length) close();
    else showStep(current.index + 1);
  }

  function start() {
    if (current) return;
    const returnFocus = document.activeElement;
    const dialog = element("dialog", "tour-dialog");
    dialog.setAttribute("aria-labelledby", "tour-title");
    dialog.setAttribute("aria-describedby", "tour-description");
    dialog.setAttribute("aria-modal", "true");
    const highlight = element("div", "tour-highlight");
    highlight.setAttribute("aria-hidden", "true");
    const panel = element("section", "tour-panel");
    const header = element("header", "tour-header");
    const counter = element("span", "tour-counter");
    const tapHint = element("span", "tour-tap-hint", "轻点屏幕继续");
    const skip = button("跳过", "tour-skip", close);
    header.append(counter, tapHint, skip);
    const title = element("h2", "tour-title");
    title.id = "tour-title";
    const description = element("p", "tour-description");
    description.id = "tour-description";
    const content = element("div", "tour-content");
    content.setAttribute("aria-live", "polite");
    content.setAttribute("aria-atomic", "true");
    content.append(title, description);
    const controls = element("div", "tour-controls");
    const previous = button("上一步", "plain-button", () => showStep(current.index - 1));
    previous.disabled = true;
    const next = button("下一步", "primary", advance);
    controls.append(previous, next);
    panel.append(header, content, controls);
    dialog.append(highlight, panel);
    dialog.addEventListener("cancel", (event) => {
      event.preventDefault();
      close();
    });
    dialog.addEventListener("click", (event) => {
      if (current && !event.target.closest("button")) advance();
    });
    document.body.append(dialog);
    current = {dialog, highlight, panel, counter, title, description, previous, next, returnFocus, index: 0};
    dialog.showModal();
    window.addEventListener("resize", position);
    window.addEventListener("scroll", position, {passive: true});
    showStep(0);
  }

  function maybeStart() {
    if (!hasSeen() && window.AppearanceBridge?.isFirstInstall?.() === true) start();
  }

  window.QingdanTour = {start, close, maybeStart};
})();
