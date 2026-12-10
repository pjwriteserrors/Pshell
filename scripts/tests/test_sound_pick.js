#!/usr/bin/env node
// core/lib/SoundPick.js, loaded as QML loads it: node scripts/tests/test_sound_pick.js
"use strict";
const fs = require("fs");
const path = require("path");
const vm = require("vm");
const assert = require("assert");

const source = fs.readFileSync(path.join(__dirname, "..", "..", "core", "lib", "SoundPick.js"), "utf8").replace(/^\.pragma library/m, "");
const box = {};
vm.runInNewContext(source + "\nthis.out = { pick, demo };", box);
const S = box.out;

const gibson = { id: "gibson", name: "Universal UI", dir: "/a/gibson", sounds: ["tick", "tick-up", "notify"] };
const glass = { id: "glass", name: "Glass", dir: "/d/glass", sounds: ["tick", "chime"], moments: { toggleOn: "chime" } };
const click = { id: "click", file: "tick" };
const toggle = { id: "toggleOn", file: "tick-up" };
const note = { id: "notification", file: "notify" };
let n = 0;
function test(name, fn) { fn(); n += 1; console.log("ok", name); }

test("a file the pack has comes from the pack", () => {
	const got = S.pick(glass, gibson, click);
	assert.strictEqual(got.path, "/d/glass/tick.wav");
	assert.strictEqual(got.pack.name, "Glass");
});
test("the pack's own mapping wins", () => {
	assert.strictEqual(S.pick(glass, gibson, toggle).path, "/d/glass/chime.wav");
});
test("what the pack lacks comes from the shell's pack", () => {
	const got = S.pick(glass, gibson, note);
	assert.strictEqual(got.path, "/a/gibson/notify.wav");
	assert.strictEqual(got.pack.id, "gibson");
});
test("no pack at all: the shell's", () => {
	assert.strictEqual(S.pick(null, gibson, click).pack.id, "gibson");
});
test("a pack's demo: click, switch, notification", () => {
	const byId = { click, toggleOn: toggle, notification: note };
	assert.deepStrictEqual(Array.from(S.demo(glass, gibson, byId)), ["/d/glass/tick.wav", "/d/glass/chime.wav", "/a/gibson/notify.wav"]);
	assert.deepStrictEqual(Array.from(S.demo(gibson, gibson, { click })), ["/a/gibson/tick.wav"]);
});
console.log(`${n} tests passed`);
