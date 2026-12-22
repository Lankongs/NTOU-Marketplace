import test from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';

const root = new URL('../', import.meta.url);

for (const file of readdirSync(root).filter(name => name.endsWith('.html'))) {
  const html = readFileSync(new URL(file, root), 'utf8');
  if (!html.includes('topArea/initTop.js')) continue;

  test(`${file} loads the theme and reserves space before navigation renders`, () => {
    const head = html.split('</head>')[0];
    const theme = head.match(/<link\b[^>]*href=["'](?:\.\/)?ocean\.css["'][^>]*>/gi) ?? [];
    assert.equal(theme.length, 1);
    assert.match(theme[0], /rel=["']stylesheet["']/);
    assert.ok(head.indexOf(theme[0]) < head.indexOf('topArea/initTop.js'));
    const slot = html.match(/<div\b[^>]*id=["']top-navbar["'][^>]*>/)?.[0];
    assert.match(slot, /\bmarket-nav-slot\b/);
  });
}
