const FieldClock = (() => {
  // Dismissing hides one message until it changes or the clock recovers;
  // Management keeps showing the current state.
  let dismissed = "";
  function paint(n) {
    const text = state.clockWarning || "";
    n.querySelector("span").textContent = text;
    n.hidden = !text || text === dismissed;
  }
  function banner() {
    const n = el("div", "clock-warning"),
      close = button(
        "Dismiss",
        () => {
          dismissed = state.clockWarning || "";
          paint(n);
        },
        "quiet",
      );
    n.id = "clock-warning";
    n.setAttribute("role", "status");
    close.setAttribute("aria-label", "Dismiss time warning");
    n.append(el("span"), close);
    paint(n);
    return n;
  }
  function warning(head, start, end, elapsed) {
    if (!Number.isFinite(head.server_time_ms)) return "";
    if (
      elapsed < 0 ||
      elapsed > 10000 ||
      Math.abs(end - start - elapsed) > 2000
    )
      return "Time check interrupted. Check again with a stable connection.";
    if (Math.abs(head.server_time_ms - (start + end) / 2) > 30000 + elapsed / 2)
      return "Browser and server time differ by more than 30 seconds. Check their time settings.";
    return (
      {
        unsynchronized:
          "Server time is not synchronized. Check the Linux time service.",
        stale: "Server time verification is stale.",
        clock_jump: "The server clock changed. Check the Linux time service.",
        unknown: "Server clock synchronization could not be verified.",
      }[head.clock_health?.status] || ""
    );
  }
  function accept(head, start, end, elapsed) {
    state.clockHead = head;
    state.clockWarning = warning(head, start, end, elapsed);
    if (!state.clockWarning) dismissed = "";
    const n = document.querySelector("#clock-warning");
    if (n) paint(n);
  }
  return { warning, accept, banner };
})();
