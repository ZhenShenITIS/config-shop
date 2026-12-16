import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { decryptLink } from '@incy/link-encoder/sync';
import { detectDevice, devices, downloads, importLink } from './clients.ts';
import { formatTraffic, readSubscription } from './panel.ts';

const url = 'https://tw1.example.org/Demo_01-test';
function payload(overrides = {}) {
  const user = {
    shortUuid: 'Demo_01-test', username: 'Тест', userStatus: 'ACTIVE',
    expiresAt: '2027-03-15T00:00:00Z', trafficUsedBytes: '1024', trafficLimitBytes: '0',
    ...overrides,
  };
  return Buffer.from(JSON.stringify({ response: { isFound: true, user, links: ['private'] } })).toString('base64');
}

test('Сборка сохраняет шаблон EJS и загружает файлы с того же домена', () => {
  const html = readFileSync(new URL('./dist/index.html', import.meta.url), 'utf8');
  assert.match(html, /data-panel="<%- panelData %>"/);
  assert.match(html, /src="\/assets\/.*\.js"/);
  assert.doesNotMatch(html, /https?:\/\//);
});

test('Берём только данные нужной подписки и публичный адрес без query и hash', () => {
  assert.deepEqual(readSubscription(payload(), url + '?ref=test#section'), {
    url, status: 'ACTIVE', expires: new Date('2027-03-15T00:00:00Z'), used: 1024, limit: 0,
  });
  const second = readSubscription(payload({ shortUuid: 'Another', userStatus: 'LIMITED' }),
    'https://tw1.example.org/sub/alias/');
  assert.equal(second.url, 'https://tw1.example.org/sub/Another');
  assert.equal(second.status, 'LIMITED');
  assert.equal(formatTraffic(1024 ** 3), '1 ГБ');
});

test('Некорректный ответ не создаёт ссылку для импорта', () => {
  for (const data of ['', 'bad', payload({ shortUuid: '../path' }), payload({ expiresAt: 'invalid' }),
    payload({ trafficLimitBytes: 'unknown' }), Buffer.from('{"response":{"isFound":false}}').toString('base64')]) {
    assert.equal(readSubscription(data, url), null);
  }
});

test('Распознаём планшет и телевизоры до определения настольной ОС', () => {
  for (const [agent, touch, device] of [
    ['Macintosh', 5, 'ios'], ['Macintosh', 0, 'macos'], ['iPhone', 0, 'ios'],
    ['Linux; Android 15', 5, 'android'], ['Linux; Android TV', 0, 'androidTV'],
    ['AppleTV tvOS', 0, 'appleTV'], ['X11; Linux', 0, 'linux'], ['Windows NT', 0, 'windows'],
  ]) assert.equal(detectDevice(agent, touch), device);
});

test('На каждой платформе три клиента, ссылки ведут на установку и импорт своей подписки', () => {
  assert.equal(Object.keys(devices).length, 7);
  for (const device of Object.keys(devices)) {
    const clients = downloads[device];
    assert.equal(Object.keys(clients).length, 3);
    assert.ok(clients.INCY);
    for (const [name, packages] of Object.entries(clients)) {
      assert.ok(packages.length);
      for (const [, href] of packages) assert.equal(new URL(href).protocol, 'https:');
      const link = importLink(name, url);
      if (name === 'INCY') {
        assert.match(link, /^incy:\/\/crypt1\//);
        assert.equal(decryptLink(link).url, url);
      } else {
        assert.ok(link.includes(url), name);
      }
    }
  }
});
