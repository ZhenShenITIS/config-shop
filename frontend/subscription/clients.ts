import { encryptLink } from '@incy/link-encoder/sync';

export const devices = {
  ios: 'iPhone и iPad', android: 'Android', windows: 'Windows', macos: 'macOS',
  linux: 'Linux', appleTV: 'Apple TV', androidTV: 'Android TV',
};
export type Device = keyof typeof devices;

export function detectDevice(agent: string, touchPoints: number): Device {
  if (/AppleTV|tvOS/i.test(agent)) return 'appleTV';
  if (/Android TV|GoogleTV|Android.*\bTV\b|AFT\w+/i.test(agent)) return 'androidTV';
  if (/Android/i.test(agent)) return 'android';
  if (/iPhone|iPad|iPod/i.test(agent) || (/Macintosh/i.test(agent) && touchPoints > 1)) return 'ios';
  if (/Macintosh|Mac OS/i.test(agent)) return 'macos';
  if (/Linux/i.test(agent)) return 'linux';
  return 'windows';
}

type Download = [label: string, url: string];
const incy = 'https://github.com/INCY-DEV/incy-platforms/releases/download/latest/';
const fl = 'https://github.com/pluralplay/FlClashX/releases/latest/download/FlClashX-';
const koala = 'https://github.com/coolcoala/clash-verge-rev-lite/releases/latest/download/Koala.Clash_';
const incyApple: Download[] = [
  ['App Store РФ', 'https://apps.apple.com/ru/app/incy/id6756943388'],
  ['App Store', 'https://apps.apple.com/us/app/incy/id6756943388'],
];
const incyAndroid: Download[] = [
  ['Google Play', 'https://play.google.com/store/apps/details?id=llc.itdev.incy'],
  ['APK', incy + 'Incy.apk'],
];
const happApple: Download[] = [
  ['App Store РФ', 'https://apps.apple.com/ru/app/happ-proxy-utility/id6783623643'],
  ['App Store', 'https://apps.apple.com/us/app/happ-proxy-utility/id6504287215'],
];
const happAndroid: Download[] = [
  ['Google Play', 'https://play.google.com/store/apps/details?id=com.happproxy'],
  ['APK', 'https://github.com/Happ-proxy/happ-android/releases/latest/download/Happ.apk'],
];

// Платформы и варианты импорта из DEFAULT_SUBPAGE_CONFIG Remnawave и incy.cc.
export const downloads: Record<Device, Record<string, Download[]>> = {
  ios: {
    INCY: incyApple, Happ: happApple,
    Streisand: [['App Store', 'https://apps.apple.com/ru/app/streisand/id6450534064']],
  },
  android: {
    INCY: incyAndroid, Happ: happAndroid,
    FlClashX: [['APK', fl + 'android-universal.apk']],
  },
  windows: {
    INCY: [['Windows x64', incy + 'incy-windows-setup.exe'], ['ARM64', incy + 'incy-windows-arm64-setup.exe']],
    Happ: [['Windows x64', 'https://github.com/Happ-proxy/happ-desktop/releases/latest/download/setup-Happ.x64.exe']],
    FlClashX: [['Windows x64', fl + 'windows-amd64-setup.exe'], ['ARM64', fl + 'windows-arm64-setup.exe']],
  },
  macos: {
    INCY: [['Apple Silicon', incy + 'incy-macos-arm64.dmg'], ['Intel', incy + 'incy-macos-intel.dmg']],
    Happ: happApple,
    FlClashX: [['Apple Silicon', fl + 'macos-arm64.dmg'], ['Intel', fl + 'macos-amd64.dmg']],
  },
  linux: {
    INCY: [
      ['DEB x64', incy + 'incy-linux-x64.deb'], ['RPM x64', incy + 'incy-linux-x64.rpm'],
      ['DEB ARM64', incy + 'incy-linux-arm64.deb'], ['RPM ARM64', incy + 'incy-linux-arm64.rpm'],
    ],
    FlClashX: [
      ['DEB x64', fl + 'linux-amd64.deb'], ['RPM x64', fl + 'linux-amd64.rpm'],
      ['DEB ARM64', fl + 'linux-arm64.deb'], ['RPM ARM64', fl + 'linux-arm64.rpm'],
    ],
    'Koala Clash': [
      ['DEB x64', koala + 'amd64.deb'], ['RPM x64', koala + 'x86_64.rpm'],
      ['DEB ARM64', koala + 'arm64.deb'], ['RPM ARM64', koala + 'aarch64.rpm'],
    ],
  },
  appleTV: {
    INCY: incyApple,
    Happ: [['App Store', 'https://apps.apple.com/us/app/happ-proxy-utility-for-tv/id6748297274']],
    Shadowrocket: [['App Store', 'https://apps.apple.com/ru/app/shadowrocket/id932747118']],
  },
  androidTV: {
    INCY: incyAndroid, Happ: happAndroid,
    vpn4tv: [['Google Play', 'https://play.google.com/store/apps/details?id=com.vpn4tv.hiddify'],
      ['APK', 'https://vpn4tv.com/download/vpn4tv.apk']],
  },
};

export function importLink(client: string, url: string) {
  switch (client) {
    case 'INCY': return encryptLink(url, { name: 'Crump VPN' });
    case 'Happ': return 'happ://add/' + url;
    case 'FlClashX': return 'flclashx://install-config?url=' + url;
    case 'Koala Clash': return 'koala-clash://install-config?url=' + url;
    case 'Streisand': return 'streisand://import/' + url;
    case 'Shadowrocket': return 'shadowrocket://add/' + url + '#Crump';
    case 'vpn4tv': return 'hiddify://import/' + url;
    default: throw new Error('Неизвестный VPN-клиент');
  }
}
