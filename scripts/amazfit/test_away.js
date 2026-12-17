#!/usr/bin/env node
// core/lib/WatchAway.js (the PC's side of "notifications to the watch only
// when away from both"), loaded as QML loads it: node scripts/amazfit/test_away.js
"use strict";
const fs = require("fs");
const path = require("path");
const vm = require("vm");
const assert = require("assert");

const source = fs.readFileSync(path.join(__dirname, "..", "..", "core", "lib", "WatchAway.js"), "utf8").replace(/^\.pragma library/m, "");
const away = {};
vm.runInNewContext(source + "\nthis.out = { atPc, phoneState, atPhone, decide, pcId, phoneId, remember, forget, keyOf };", away);
const A = away.out;

const now = 1796900000 * 1000;
const t = now / 1000;
let n = 0;
function test(name, fn) { fn(); n += 1; console.log("ok", name); }

test("at the PC nothing goes", () => {
	assert.strictEqual(A.decide(false, {}, now), "at-pc");
	assert.strictEqual(A.decide(false, { owner: false, inUse: false, at: t }, now), "at-pc");
});
test("away from the PC and the phone not heard of: it goes", () => {
	assert.strictEqual(A.decide(true, {}, now), "deliver");
	assert.strictEqual(A.decide(true, null, now), "deliver");
});
test("the phone in use: nothing goes", () => {
	assert.strictEqual(A.decide(true, { owner: false, inUse: true, at: t - 30 }, now), "at-phone");
});
test("an old word of the phone counts for nothing", () => {
	assert.strictEqual(A.decide(true, { owner: false, inUse: true, at: t - 601 }, now), "deliver");
	assert.strictEqual(A.decide(true, { owner: true, inUse: true, at: t - 3600 }, now), "deliver");
});
test("the phone holds the link: the PC never sends", () => {
	assert.strictEqual(A.decide(true, { owner: true, inUse: false, at: t - 10 }, now), "phone-owns");
	assert.strictEqual(A.decide(false, { owner: true, inUse: true, at: t }, now), "phone-owns");
});
test("ids: PC below 2^30, phone from 2^30, stable", () => {
	assert.ok(A.pcId(123) === 123 && A.pcId(-5) === 5 && A.pcId(2 ** 31 + 7) < 2 ** 30);
	const id = A.phoneId("0|com.whatsapp|1|null|10123");
	assert.ok(id >= 2 ** 30 && id < 2 ** 31);
	assert.strictEqual(id, A.phoneId("0|com.whatsapp|1|null|10123"));
	assert.notStrictEqual(id, A.phoneId("0|com.whatsapp|2|null|10123"));
});
test("one way per notification: unchanged not again, changed under the same id", () => {
	let r = A.remember({}, "k1", "Anna\u0000Hi");
	assert.ok(r.send);
	const id = r.id;
	r = A.remember(r.sent, "k1", "Anna\u0000Hi");
	assert.ok(!r.send && r.id === id);
	r = A.remember(r.sent, "k1", "Anna\u0000Hi again");
	assert.ok(r.send && r.id === id);
	assert.strictEqual(A.keyOf(r.sent, id), "k1");
	const gone = A.forget(r.sent, "k1");
	assert.strictEqual(gone.id, id);
	assert.strictEqual(A.keyOf(gone.sent, id), "");
	assert.strictEqual(A.forget(gone.sent, "k1").id, -1);
});
test("the base app's phone.status: in use, or put away within 30 s", () => {
	assert.strictEqual(A.atPhone({ inUse: true, since: now - 3600000 }, null, now), true);
	assert.strictEqual(A.atPhone({ inUse: false, since: now - 10000 }, null, now), true);
	assert.strictEqual(A.atPhone({ inUse: false, since: now - 31000 }, null, now), false);
	// it says so, so the Health app's older word does not count
	assert.strictEqual(A.atPhone({ inUse: false, since: now - 60000 }, { inUse: true, at: t }, now), false);
});
test("a base app without inUse: the Health app's word", () => {
	assert.strictEqual(A.atPhone({ battery: 80 }, { inUse: true, at: t - 30 }, now), true);
	assert.strictEqual(A.atPhone(null, { inUse: true, at: t - 601 }, now), false);
	assert.strictEqual(A.atPhone(null, null, now), false);
});
test("the phone in use by phone.status: nothing goes to the watch", () => {
	assert.strictEqual(A.decide(true, null, now, { inUse: true, since: now - 1000 }), "at-phone");
	assert.strictEqual(A.decide(true, null, now, { inUse: false, since: now - 5000 }), "at-phone");
	assert.strictEqual(A.decide(true, null, now, { inUse: false, since: now - 60000 }), "deliver");
});
test("at the PC: input within the minute, or a player that holds idle off", () => {
	assert.strictEqual(A.atPc(false, false, false, false, false), true);
	assert.strictEqual(A.atPc(true, false, false, false, false), false);
	assert.strictEqual(A.atPc(false, true, true, false, false), false);
	// a video plays: still here
	assert.strictEqual(A.atPc(false, true, false, false, false), true);
	// ... but not after hours without input
	assert.strictEqual(A.atPc(false, true, false, true, false), false);
	// the shell's own keep-awake says nothing about the user
	assert.strictEqual(A.atPc(false, true, false, false, true), false);
	assert.strictEqual(A.atPc(true, false, false, false, false), false);
});
console.log(`${n} tests ok`);
