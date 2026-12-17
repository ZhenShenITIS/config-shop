import '@mantine/core/styles.css';
import '@fontsource-variable/golos-text';
import '@fontsource/lato/latin-400.css';
import '@fontsource/lato/latin-700.css';
import '../src/styles.css';
import './style.css';

import { Alert, Button, MantineProvider, Modal, NativeSelect, SegmentedControl } from '@mantine/core';
import { useClipboard } from '@mantine/hooks';
import {
  ArrowUpRight, Check, ChevronRight, Copy, Download, Headphones, Laptop, Monitor, MonitorSmartphone,
  QrCode, Smartphone, TabletSmartphone, Tv, TvMinimal, type LucideIcon,
} from 'lucide-react';
import { QRCodeSVG } from 'qrcode.react';
import { useMemo, useState } from 'react';
import { createRoot } from 'react-dom/client';
import logoUrl from '../src/assets/logo-snowflake.svg?no-inline';
import { DeviceIllustration } from '../src/device-illustration';
import { theme } from '../src/theme';
import { TrafficNote } from '../src/traffic-note';
import { detectDevice, devices, downloads, importLink, type Device } from './clients';
import { formatTraffic, readSubscription, type Subscription } from './panel';

const site = 'https://crumpapp.xyz';
const dashboard = site + '/dashboard';
const icons: Record<Device, LucideIcon> = {
  ios: TabletSmartphone, android: Smartphone, windows: Monitor, macos: Laptop,
  linux: MonitorSmartphone, androidTV: Tv, appleTV: TvMinimal,
};
const deviceKeys = Object.keys(devices) as Device[];
const detected = detectDevice(navigator.userAgent, navigator.maxTouchPoints);

function Header() {
  return <header className="site-header">
    <div className="site-inner header-inner">
      <a className="wordmark" href={site}>
        <img className="brand-logo" src={logoUrl} alt="" width={36} height={36} />Crump
      </a>
      <div className="header-actions">
        <a className="nav-link" aria-label="Поддержка" href={dashboard + '?view=support'}>
          <Headphones size={20} /><span>Поддержка</span>
        </a>
        <Button className="header-cta" component="a" href={dashboard}>Личный кабинет</Button>
      </div>
    </div>
  </header>;
}

function SubscriptionBanner({ subscription }: { subscription: Subscription }) {
  const { url, status, expires, used, limit } = subscription;
  const [qr, setQr] = useState(false);
  const clipboard = useClipboard({ timeout: 2500 });
  const active = status === 'ACTIVE';
  const date = expires.toLocaleDateString('ru-RU', { day: 'numeric', month: 'long', year: 'numeric' });
  const label = active ? 'Активна до ' + date : status === 'EXPIRED' ? 'Истекла ' + date
    : status === 'LIMITED' ? 'Трафик исчерпан' : 'Подписка отключена';

  return <section className="guide-banner">
    <div className="site-inner guide-intro">
      <div>
        <h1>Настройка <span>VPN</span></h1>
        <div className="guide-summary">
          <span className={active ? 'is-active' : 'is-inactive'}>{label}</span>
          <span>Платный трафик* {formatTraffic(used)} из {limit ? formatTraffic(limit) : '∞'}</span>
          <TrafficNote />
        </div>
        {active ? <div className="guide-actions">
          <Button onClick={() => clipboard.copy(url)} leftSection={clipboard.copied ? <Check /> : <Copy />}>
            {clipboard.copied ? 'Скопировано' : 'Скопировать ссылку'}
          </Button>
          <Button variant="white" leftSection={<QrCode />} onClick={() => setQr(true)}>QR-код</Button>
        </div> : <Button component="a" href={dashboard}>Управлять подпиской</Button>}
        {clipboard.error && <label className="copy-fallback">Скопируйте ссылку вручную
          <input readOnly value={url} onFocus={event => event.currentTarget.select()} />
        </label>}
        <Modal opened={qr} onClose={() => setQr(false)} centered size="sm" title="Ваша подписка">
          <div className="guide-qr">
            <QRCodeSVG value={url} size={224} marginSize={4} title="QR-код подписки Crump" />
            <p>Отсканируйте код в VPN-клиенте на другом устройстве. Не передавайте код и ссылку другим людям.</p>
          </div>
        </Modal>
      </div>
      <DeviceIllustration />
    </div>
  </section>;
}

function Transfer({ device, client, url }: { device: Device; client: string; url: string }) {
  const link = useMemo(() => importLink(client, url), [client, url]);
  const tv = device === 'androidTV' || device === 'appleTV';
  if (tv && detected !== device) {
    if (client === 'INCY' || client === 'Happ') {
      return <>
        <p>Добавьте подписку в {client} на телефоне. {client === 'INCY'
          ? 'На телевизоре откройте экран добавления подписки. В INCY на телефоне отсканируйте QR-код с экрана ТВ или введите код из восьми символов.'
          : 'Подключите телефон и телевизор к одной сети Wi-Fi. В Happ на телефоне отсканируйте QR-код с экрана ТВ и выберите подписку для отправки.'}</p>
        {(detected === 'ios' || detected === 'android') &&
          <Button component="a" href={link} rightSection={<ArrowUpRight />}>Добавить на телефон</Button>}
      </>;
    }
    if (client === 'vpn4tv') {
      return <>
        <p>Скопируйте ссылку вверху страницы. Подключите телефон и телевизор к одной сети Wi-Fi.
          В vpn4tv откройте «Параметры» → «Импорт по локальной сети».
          Откройте показанный адрес на телефоне и вставьте ссылку.</p>
        <a href="https://vpn4tv.com/quick-guide.html" target="_blank" rel="noreferrer">Инструкция vpn4tv</a>
      </>;
    }
    return <p>Скопируйте ссылку на iPhone. В Shadowrocket на Apple TV нажмите «+», выберите
      тип Subscribe и вставьте ссылку с помощью клавиатуры iPhone.</p>;
  }
  return <>
    <p>Разрешите браузеру открыть {client} и подтвердите импорт.</p>
    <Button component="a" href={link} rightSection={<ArrowUpRight />}>Добавить в {client}</Button>
    <details>
      <summary>Приложение не открылось?</summary>
      <p>Скопируйте ссылку вверху страницы. {client === 'FlClashX'
        ? 'В разделе «Профили» нажмите «+», выберите URL и вставьте ссылку.'
        : client === 'Koala Clash' ? 'Нажмите «Добавить профиль», вставьте ссылку и выберите «Импорт».'
        : 'В приложении добавьте подписку по URL или из буфера обмена.'}</p>
    </details>
  </>;
}

function Guide({ device, url }: { device: Device; url: string }) {
  const [client, setClient] = useState('INCY');
  const tv = device === 'appleTV' || device === 'androidTV';
  return <section className="guide-steps">
    <h2>Приложение</h2>
    <SegmentedControl aria-label="Приложение" fullWidth data={Object.keys(downloads[device])}
      value={client} onChange={setClient} />
    <ol>
      <li>
        <h3>Установите {client}</h3>
        {tv && <p>Найдите {client} в магазине приложений на телевизоре и откройте его после установки.</p>}
        {client === 'INCY' && ['windows', 'macos', 'linux'].includes(device) &&
          <p>Версия для компьютера пока в раннем доступе. Если она работает нестабильно, попробуйте FlClashX.</p>}
        {client === 'Koala Clash' && <p>Koala Clash конфликтует с Clash Verge Rev. Если он уже установлен, выберите другой клиент.</p>}
        <div className="guide-actions">
          {downloads[device][client].map(([label, href]) =>
            <Button component="a" href={href} key={label} target="_blank" rel="noreferrer"
              variant="light" leftSection={<Download />}>{label}</Button>)}
        </div>
      </li>
      <li>
        <h3>Добавьте подписку</h3>
        <Transfer device={device} client={client} url={url} />
      </li>
      <li>
        <h3>Включите VPN</h3>
        <p>{client === 'FlClashX'
          ? 'Выберите добавленный профиль в разделе «Профили» и нажмите кнопку запуска на панели управления. '
            + (device === 'android' ? 'Разрешите VPN-подключение.' : 'Включите режим TUN. Сервер можно сменить в разделе «Прокси».')
          : 'Выберите сервер в ' + client + ', нажмите кнопку подключения и разрешите создание VPN-соединения.'}</p>
      </li>
    </ol>
  </section>;
}

function App({ subscription }: { subscription: Subscription | null }) {
  const [device, setDevice] = useState(detected);
  const Icon = icons[device];
  if (!subscription) return <Alert className="site-inner" mt="xl" color="orange" title="Не удалось загрузить подписку">
    Откройте свежую ссылку из <a href={dashboard}>личного кабинета</a> или Telegram-бота.
  </Alert>;
  return <main>
    <SubscriptionBanner subscription={subscription} />
    {subscription.status === 'ACTIVE' && <div className="site-inner guide-layout">
      <section className="guide-devices">
        <h2>Устройство</h2>
        <NativeSelect aria-label="Устройство" size="md" leftSection={<Icon size={20} />}
          data={deviceKeys.map(value => ({ value, label: devices[value] }))}
          value={device} onChange={event => setDevice(event.currentTarget.value as Device)} />
        <div className="guide-options">
          {deviceKeys.map(key => {
            const DeviceIcon = icons[key];
            return <button key={key} aria-pressed={key === device} onClick={() => setDevice(key)}>
              <DeviceIcon size={21} />{devices[key]}{key === device && <ChevronRight size={19} />}
            </button>;
          })}
        </div>
      </section>
      <Guide key={device} device={device} url={subscription.url} />
    </div>}
  </main>;
}

const panel = document.getElementById('sbpg');
const subscription = import.meta.env.DEV ? {
  url: 'https://example.invalid/demo', status: 'ACTIVE', expires: new Date('2027-03-15'),
  used: 15.3 * 1024 ** 3, limit: 100 * 1024 ** 3,
} : readSubscription(panel?.dataset.panel ?? '', location.href);
panel?.remove();

createRoot(document.getElementById('root')!).render(
  <MantineProvider theme={theme}>
    <Header />
    <App subscription={subscription} />
  </MantineProvider>,
);
