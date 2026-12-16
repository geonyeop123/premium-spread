// #223 AC20 실화면 확인. 브라우저가 내는 /api/v1/** 요청을 page.route 로 가로채 mock 으로 답한다 — 사용자 api(8080)에는 요청이 가지 않는다.
// 사용: node ac20.mjs <baseUrl> <outDir> <repoWebDir>
import { chromium } from 'playwright-core';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const [baseUrl = 'http://localhost:3223', outDir = './out', webDir] = process.argv.slice(2);
mkdirSync(outDir, { recursive: true });
const fx = await import(join(webDir, 'src/test/liveFixtures.ts'));
const CHROME = `${process.env.HOME}/.cache/ms-playwright/chromium-1234/chrome-linux64/chrome`;
const log = [];
const say = (s) => { console.log(s); log.push(s); };

const USER = { id: 1, email: 'tester@example.com', nickname: 'tester' };

function json(route, status, body, { dateHeader = true } = {}) {
  const headers = { 'content-type': 'application/json' };
  if (dateHeader) headers['date'] = new Date().toUTCString(); // 실제(서버) 시각
  return route.fulfill({ status, headers, body: body === undefined ? '' : JSON.stringify(body) });
}

async function mockApi(page, { dateHeader = true, counts = {} } = {}) {
  await page.route('**/api/v1/**', (route) => {
    const url = new URL(route.request().url());
    const p = url.pathname.replace('/api/v1', '');
    counts[p] = (counts[p] ?? 0) + 1;
    const o = { dateHeader };
    if (p === '/members/me') return json(route, 200, USER, o);
    if (p === '/premiums/current/BTC') {
      return json(route, 200, {
        symbol: 'BTC', premiumRate: 1.23, koreaPrice: 150000000, foreignPrice: 100000,
        foreignPriceInKrw: 148180000, fxRate: 1480.5,
        observedAt: new Date(Date.now() - 3000).toISOString(), // 실제 시각 기준 3초 전 관측
      }, o);
    }
    if (p === '/account-pnl/live') return json(route, 200, fx.holdingLive(), o);
    if (p === '/account-pnl/live/series') return json(route, 200, fx.FIXTURE_SERIES, o);
    if (p === '/account-pnl/summary') return json(route, 200, fx.FIXTURE_SUMMARY, o);
    if (p.startsWith('/premiums/aggregation/')) return json(route, 200, { data: [] }, o);
    return json(route, 404, { message: 'not mocked' }, o);
  });
}

async function premiumStatus(skewMs, dateHeader) {
  const ctx = await browser.newContext({ viewport: { width: 1280, height: 900 } });
  const page = await ctx.newPage();
  await page.clock.install({ time: Date.now() + skewMs }); // 브라우저 시계를 어긋나게
  await mockApi(page, { dateHeader });
  await page.goto(`${baseUrl}/`);
  const status = page.getByTestId('premium-status');
  await status.waitFor({ timeout: 60_000 });
  await page.waitForTimeout(2500); // 1초 시계가 몇 번 돈 뒤
  const label = (await status.innerText()).trim();
  const name = `premium-card_skew${skewMs >= 0 ? '+' : ''}${skewMs / 1000}s_${dateHeader ? 'date' : 'nodate'}.png`;
  await page.screenshot({ path: join(outDir, name) });
  await ctx.close();
  return { label, name };
}

const browser = await chromium.launch({ executablePath: CHROME, headless: true });
let ok = true;
try {
  // 1) 김프 카드 신선도 — Date 헤더가 있으면 PC 시계 ±30초에도 실시간
  for (const skew of [30_000, -30_000]) {
    const r = await premiumStatus(skew, true);
    const pass = r.label === '실시간';
    ok &&= pass;
    say(`[premium] browser clock ${skew > 0 ? '+' : ''}${skew / 1000}s, Date header O → "${r.label}" ${pass ? 'PASS' : 'FAIL'} (${r.name})`);
  }
  // 대조군: Date 헤더가 없으면 브라우저 시계로 돌아가 +30초에서 지연이 된다(테스트가 둔감하지 않다는 확인)
  {
    const r = await premiumStatus(30_000, false);
    const pass = r.label === '지연';
    ok &&= pass;
    say(`[premium] control: browser clock +30s, Date header X → "${r.label}" ${pass ? 'PASS (expected 지연)' : 'FAIL'} (${r.name})`);
  }

  // 2) /stats 순손익 추이 — 줌·이동한 범위가 60초 폴링 한 번 뒤에도 그대로
  {
    const ctx = await browser.newContext({ viewport: { width: 1280, height: 1000 } });
    const page = await ctx.newPage();
    await page.clock.install({ time: Date.now() });
    const counts = {};
    await mockApi(page, { counts });
    await page.goto(`${baseUrl}/stats`);
    const panel = page.locator('section, div').filter({ has: page.getByTestId('exit-premium') }).last();
    await page.getByTestId('exit-premium').waitFor({ timeout: 60_000 });
    const canvasBox = panel.locator('canvas').first();
    await canvasBox.waitFor();
    await page.waitForTimeout(800);
    const chart = panel.locator('canvas').first().locator('xpath=ancestor::div[1]/ancestor::div[1]');
    const box = await panel.locator('canvas').first().boundingBox();
    const shot = async (n) => { await page.mouse.move(5, 5); await page.waitForTimeout(400); return panel.screenshot({ path: join(outDir, n) }); };

    const initial = await shot('stats-trend_1_initial.png');
    const cx = box.x + box.width / 2;
    const cy = box.y + box.height / 2;
    await page.mouse.move(cx, cy);
    for (let i = 0; i < 4; i += 1) await page.mouse.wheel(0, -240); // 줌 인
    await page.waitForTimeout(300);
    await page.mouse.move(cx, cy);
    await page.mouse.down();
    await page.mouse.move(cx + 180, cy, { steps: 12 }); // 왼쪽(과거)으로 이동
    await page.mouse.up();
    const zoomed = await shot('stats-trend_2_zoomed.png');
    const changed = !initial.equals(zoomed);
    say(`[stats] zoom/pan changed the chart: ${changed ? 'PASS' : 'FAIL'}`);
    ok &&= changed;

    const before = counts['/account-pnl/live/series'] ?? 0;
    await page.clock.runFor(61_000); // 60초 폴링 한 번
    await page.waitForFunction(() => true);
    for (let i = 0; i < 50 && (counts['/account-pnl/live/series'] ?? 0) <= before; i += 1) await page.waitForTimeout(100);
    const after = counts['/account-pnl/live/series'] ?? 0;
    const polled = after > before;
    say(`[stats] series poll fired after 61s: ${polled ? 'PASS' : 'FAIL'} (requests ${before} → ${after})`);
    ok &&= polled;
    await page.waitForTimeout(800);
    const afterPoll = await shot('stats-trend_3_after_poll.png');
    const kept = zoomed.equals(afterPoll);
    say(`[stats] visible range kept after poll (pixel-identical): ${kept ? 'PASS' : 'FAIL'}`);
    ok &&= kept;
    void chart;
    await ctx.close();
  }
} finally {
  await browser.close();
}
say(ok ? 'AC20 RESULT: PASS' : 'AC20 RESULT: FAIL');
writeFileSync(join(outDir, 'ac20.log'), `${log.join('\n')}\n`);
process.exit(ok ? 0 : 1);
