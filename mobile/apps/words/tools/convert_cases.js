// The PC converter's answers (core/lib/Convert.js) as the fixture the phone's port is tested
// against: node mobile/apps/words/tools/convert_cases.js > mobile/apps/words/src/test/resources/convert-cases.json
"use strict";
const fs = require("fs"), vm = require("vm");
const src = fs.readFileSync(require("path").join(__dirname, "../../../../core/lib/Convert.js"), "utf8").replace(/^\.pragma library/m, "");
const ctx = {};
vm.runInNewContext(src + "\nthis.convert = convert;", ctx);
const rates = { eur: 1, usd: 1.0831, gbp: 0.85124, chf: 0.95352, jpy: 167.663, cad: 1.4712, aud: 1.6234, cny: 7.8123, sek: 11.234, nok: 11.612, dkk: 7.4601, pln: 4.3012, czk: 25.123, try: 35.21, inr: 90.123, btc: 0.0000105321, eth: 0.000312, xau: 0.000341, abcdef: 2, huf: 401.2 };
const queries = ["5 kg in lb", "100 usd in eur", "72 f in c", "1/2 cup in ml", "3 h in min", "500 mb in gib", "8 l/100km in mpg", "255 in hex",
	"0xff", "10 km mi", "72 f c", "100 usd eur", "1/2 cup ml", "1010 bin dec", "ff hex", "0b1010", "0o17 dec", "zz hex", "99999999999999999999 in hex",
	"14:30+2h", "17:00-8:30", "9:00 + 1h30 - 15min", "4pm+3h", "23:00 + 2h", "14:30", "$100", "100€ in usd", "5 kg", "5 kg g", "1,5 km in m", "1.234,5 m in km",
	"10 m^2 in ft2", "1e3 g kg", "3 stunden in minuten", "2 tassen in ml", "100 kmh in mph", "1 gb in mb", "30 mpg", "1 ly in km", "abc", "5 foo", "100 eur",
	"1 btc in usd", "100 usd → chf", "12 xyz in m", "-40 c f", "0 k in c", "1 kg to lb", "5 l/100km mpg", "1 xau eur", "1000 huf", "2 fl oz ml", "1 m³ l",
	"90 deg rad", "1 kwh kj", "100 ps kw", "1 bar psi", "1'000'000 mm km", "12 in cm", "6 ft in m", "1 lb", "0.001 mg kg", "1 yr s", "3 weeks in days", "100 usd jp"];
const out = [];
for (const q of queries) {
	const r = ctx.convert(q, rates);
	out.push({ query: q, rates: true, result: JSON.parse(JSON.stringify(r)) });
}
for (const q of ["100 usd eur", "5 kg in lb", "100 eur", "100 usd jpy"]) out.push({ query: q, rates: false, result: JSON.parse(JSON.stringify(ctx.convert(q, null))) });
process.stdout.write(JSON.stringify({ rates, cases: out }, null, 1));
