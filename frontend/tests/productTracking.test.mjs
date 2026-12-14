import test from "node:test";
import assert from "node:assert/strict";
import vm from "node:vm";
import { readFile } from "node:fs/promises";
const source = await readFile(new URL("../javascripts/product/productTracking.js", import.meta.url), "utf8");
const deferred = () => { let resolve; const promise = new Promise(r => resolve = r); return { promise, resolve }; };
async function fixture(api, mutation) {
  const alerts = [];
  const buttons = [0,1].map(() => ({
    disabled: false, icon: {}, text: {}, attrs: {}, classes: new Set(),
    querySelector(s) { return s === "i" ? this.icon : this.text; },
    setAttribute(k,v) { this.attrs[k] = v; },
    get classList() { return { toggle: (k,v) => v ? this.classes.add(k) : this.classes.delete(k) }; },
  }));
  const context = vm.createContext({ document: { querySelectorAll: () => buttons }, alert: m => alerts.push(m) });
  const module = new vm.SourceTextModule(source, { context });
  await module.link(s => {
    const n = s.includes("auth/api") ? "api" : "requestWithCsrf";
    return new vm.SyntheticModule([n], function () { this.setExport(n, n === "api" ? api : mutation); }, { context });
  });
  await module.evaluate();
  return { setup: module.namespace.setupTrackButtons, buttons, alerts };
}
test("restores saved state on both buttons", async () => {
  const f = await fixture(async () => ({ following: true })); await f.setup("p");
  for (const b of f.buttons) { assert.equal(b.attrs["aria-pressed"], "true"); assert.equal(b.disabled,false); }
});
test("PUT then DELETE; double clicks do not duplicate requests", async () => {
  const calls = [], pending = deferred();
  const f = await fixture(async () => ({ following:false }), async (p,o) => {
    calls.push(o.method); return calls.length === 1 ? pending.promise : { following:false };
  });
  await f.setup("p"); const first=f.buttons[0].onclick(); await f.buttons[1].onclick();
  assert.equal(calls.length,1); assert.equal(f.buttons[0].attrs["aria-pressed"],"false");
  pending.resolve({ following:true }); await first;
  assert.equal(f.buttons[1].attrs["aria-pressed"],"true");
  await f.buttons[1].onclick(); assert.deepEqual(calls,["PUT","DELETE"]);
});
test("failed write preserves saved state and allows retry", async () => {
  const f=await fixture(async()=>({following:true}),async()=>{throw new Error("offline");});
  await f.setup("p"); await f.buttons[0].onclick();
  assert.equal(f.buttons[0].attrs["aria-pressed"],"true"); assert.equal(f.buttons[0].disabled,false); assert.equal(f.alerts[0],"offline");
});
test("anonymous visitor cannot write", async () => {
  let writes=0;
  const f=await fixture(async()=>{throw Object.assign(new Error("login"),{status:401});},async()=>{writes++;});
  await f.setup("p"); f.buttons[0].onclick(); assert.equal(writes,0); assert.match(f.alerts[0],/登入/);
});
test("failed initial lookup retries reading before writing", async () => {
  let reads=0,writes=0;
  const f=await fixture(async()=>{if(++reads===1)throw new Error("offline");return {following:true};},async()=>{writes++;return {following:false};});
  await f.setup("p"); await f.buttons[0].onclick(); assert.equal(writes,0);
  assert.equal(f.buttons[0].attrs["aria-pressed"],"true"); await f.buttons[0].onclick(); assert.equal(writes,1);
});
test("stale load cannot overwrite a newer product", async () => {
  const pending=deferred();
  const f=await fixture(p=>p.includes("old")?pending.promise:Promise.resolve({following:false}));
  const old=f.setup("old"); await f.setup("new"); pending.resolve({following:true}); await old;
  assert.equal(f.buttons[0].attrs["aria-pressed"],"false");
});
