const { JSDOM } = require("jsdom");
const fs = require("fs");
const html = fs.readFileSync(process.argv[2], "utf8");
const errors = [];
const dom = new JSDOM(html, { url: "https://example.org/", runScripts: "dangerously", pretendToBeVisual: true,
  beforeParse(w) {
    w.HTMLCanvasElement.prototype.getContext = () => new Proxy({}, { get: (t, p) => p === "createLinearGradient" || p === "createRadialGradient" ? () => ({ addColorStop() {} }) : () => {} });
    w.Element.prototype.scrollIntoView = function () {};
    w.addEventListener("error", e => errors.push(e.message));
  } });
const w = dom.window, d = w.document;
const key = (k, type = "keydown") => d.dispatchEvent(new w.KeyboardEvent(type, { key: k, bubbles: true }));
const wait = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  await wait(100);
  const st = () => JSON.parse(w.localStorage.getItem("launcher-bravia") || "{}");
  console.log("dock apps:", d.querySelectorAll("#dock .app").length, "| thumbs:", d.querySelectorAll("#thumbs .th").length);
  key("ArrowUp"); key("ArrowRight"); key("ArrowRight"); key("ArrowRight"); key("Enter");
  console.log("settings open:", d.getElementById("stage").classList.contains("set-open"), "| cats:", d.querySelectorAll("#cats .cat").length);
  key("ArrowRight"); key("ArrowRight"); // into Estilo, step theme
  console.log("theme after →:", st().theme);
  key("ArrowDown"); key("ArrowRight"); console.log("glass:", st().glass, "solid?", d.getElementById("stage").classList.contains("solid"));
  key("Escape"); key("ArrowDown"); key("ArrowDown"); key("Enter"); // Fila de apps
  for (let i = 0; i < 5; i++) key("ArrowDown"); key("ArrowRight"); console.log("row:", st().row);
  key("Escape"); key("ArrowDown"); key("Enter"); key("ArrowDown"); key("ArrowDown"); key("Enter"); console.log("wx:", st().wx, "| wx text:", d.getElementById("wx").textContent);
  key("ArrowDown"); key("Enter"); const ci = d.getElementById("cityIn"); console.log("city input:", !!ci);
  ci.value = "Huelva"; ci.dispatchEvent(new w.KeyboardEvent("keydown", { key: "Enter", bubbles: true }));
  console.log("city:", st().city, "| wx:", d.getElementById("wx").textContent);
  key("Escape"); key("Escape"); console.log("mode after close: top on?", d.getElementById("top").classList.contains("on"));
  key("ArrowDown"); console.log("row hidden (row=down):", d.getElementById("stage").classList.contains("row-hidden"));
  key("ArrowDown"); console.log("row shown:", !d.getElementById("stage").classList.contains("row-hidden"));
  key("ArrowDown"); key("Enter"); await wait(700); key("Enter", "keyup");
  console.log("grid menu:", [...d.querySelectorAll("#menu [data-m]")].map(e => e.textContent).join(" / "));
  key("Escape"); key("ArrowUp"); key("Enter"); await wait(700); key("Enter", "keyup");
  console.log("dock menu:", [...d.querySelectorAll("#menu [data-m]")].map(e => e.textContent).join(" / "));
  key("Escape");
  d.querySelector("#thumbs .th .yes").dispatchEvent(new w.MouseEvent("click", { bubbles: true }));
  console.log("votes:", JSON.stringify(st().votes), "| summary:", d.getElementById("sumTxt").value.split("\n")[1]);
  console.log("ERRORS:", errors.length ? errors : "none");
  process.exit(0);
})();
