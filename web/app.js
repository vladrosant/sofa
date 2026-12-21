const $ = (selector) => document.querySelector(selector);
const statusEl = $("#status");
const pairPanel = $("#pair");
const remote = $("#remote");
let token = sessionStorage.getItem("sofa-token");
let pendingX = 0, pendingY = 0, frame = 0, lastTouch = 0, moved = false;
const activePointers = new Set();

function connected(value) {
  pairPanel.hidden = value;
  remote.hidden = !value;
  statusEl.textContent = value ? "Connected" : "Not paired";
  statusEl.classList.toggle("connected", value);
}

async function action(path, data = {}) {
  if (!token) return;
  const session = token;
  try {
    const response = await fetch(`/api/${path}`, {
      method: "POST", headers: {"Content-Type": "application/json", "Authorization": `Bearer ${token}`},
      body: JSON.stringify(data)
    });
    if (session !== token) return;
    if (response.status === 401) {
      sessionStorage.removeItem("sofa-token"); token = null; connected(false);
      throw new Error("Pair again to continue.");
    }
    const result = await response.json();
    if (!response.ok) throw new Error(result.error || "Could not send that action.");
    if (result.paused) throw new Error("Paused on PC");
    if (session === token) connected(true);
  } catch (error) {
    if (session !== token) return;
    statusEl.textContent = error.message === "Failed to fetch" ? "Connection lost" : error.message;
    statusEl.classList.remove("connected");
  }
}

if (token) action("ping");
setInterval(() => { if (token && !document.hidden) action("ping"); }, 5000);

$("#pair-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  const pin = $("#pin").value.trim();
  const button = event.currentTarget.querySelector("button");
  button.disabled = true;
  $("#pair-error").textContent = "";
  try {
    const response = await fetch("/api/pair", {method: "POST", headers: {"Content-Type": "application/json"}, body: JSON.stringify({pin})});
    const result = await response.json();
    if (!response.ok) throw new Error(result.error || "Pairing failed.");
    token = result.token;
    $("#pin").value = "";
    sessionStorage.setItem("sofa-token", token);
    connected(true);
  } catch (error) {
    $("#pair-error").textContent = error.message === "Failed to fetch" ? "Could not reach your computer. Check that it’s on and both devices share Wi-Fi." : error.message;
  } finally { button.disabled = false; }
});

$("#disconnect").addEventListener("click", () => {
  action("disconnect");
  sessionStorage.removeItem("sofa-token"); token = null; connected(false);
});
document.querySelectorAll("[data-click]").forEach((button) => button.addEventListener("click", () => action("click", {button: button.dataset.click})));
document.querySelectorAll("[data-key]").forEach((button) => {
  button.addEventListener("pointerdown", (event) => { event.preventDefault(); action("key", {key: button.dataset.key}); });
});

const pad = $("#pad");
let sending = false, multi = false, latest = 0;
function flushMove() {
  frame = 0;
  if (sending) return;
  if (performance.now() - latest > 160) { pendingX = pendingY = 0; return; }
  const dx = Math.max(-600, Math.min(600, Math.round(pendingX)));
  const dy = Math.max(-600, Math.min(600, Math.round(pendingY)));
  pendingX = 0; pendingY = 0;
  if (!dx && !dy) return;
  sending = true;
  action("move", {dx: Math.max(-600, Math.min(600, Math.round(dx * 1.7))), dy: Math.max(-600, Math.min(600, Math.round(dy * 1.7)))}).finally(() => {
    sending = false;
    if (!frame && (pendingX || pendingY)) frame = requestAnimationFrame(flushMove);
  });
}
pad.addEventListener("pointerdown", (event) => {
  event.preventDefault(); pad.setPointerCapture(event.pointerId); activePointers.add(event.pointerId);
  if (activePointers.size === 1) { multi = moved = false; lastTouch = Date.now(); }
  else multi = moved = true;
  pad.dataset.x = event.clientX; pad.dataset.y = event.clientY;
});
pad.addEventListener("pointermove", (event) => {
  if (!pad.hasPointerCapture(event.pointerId) || multi) return;
  latest = performance.now();
  const dx = event.clientX - Number(pad.dataset.x), dy = event.clientY - Number(pad.dataset.y);
  if (dx || dy) moved = true;
  pendingX += dx; pendingY += dy; pad.dataset.x = event.clientX; pad.dataset.y = event.clientY;
  if (!frame) frame = requestAnimationFrame(flushMove);
});
pad.addEventListener("pointerup", (event) => {
  if (pad.hasPointerCapture(event.pointerId)) pad.releasePointerCapture(event.pointerId);
  activePointers.delete(event.pointerId);
  if (activePointers.size === 0 && !moved && Date.now() - lastTouch < 500) action("click", {button: "left"});
});

for (const event of ["pointercancel","lostpointercapture"]) pad.addEventListener(event, e => {
  if (activePointers.delete(e.pointerId)) moved = true;
});
pad.addEventListener("wheel", (event) => {
  event.preventDefault(); action("scroll", {amount: Math.max(-3, Math.min(3, Math.round(event.deltaY / 100)))});
}, {passive: false});
pad.addEventListener("touchstart", (event) => { if (event.touches.length === 2) pad.dataset.scrollY = event.touches[0].clientY; }, {passive: true});
pad.addEventListener("touchmove", (event) => {
  if (event.touches.length !== 2) return;
  const y = event.touches[0].clientY, delta = y - Number(pad.dataset.scrollY || y);
  if (Math.abs(delta) >= 22) { action("scroll", {amount: delta < 0 ? 1 : -1}); pad.dataset.scrollY = y; }
}, {passive: true});
