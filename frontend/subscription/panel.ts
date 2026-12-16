export interface Subscription {
  url: string;
  status: string;
  expires: Date;
  used: number;
  limit: number;
}

// Subscription Page передаёт ответ GET /api/sub/{shortUuid}/info в EJS-шаблон.
export function readSubscription(data: string, href: string): Subscription | null {
  try {
    const bytes = Uint8Array.from(atob(data), c => c.charCodeAt(0));
    const { response } = JSON.parse(new TextDecoder().decode(bytes));
    const user = response?.user;
    if (!response?.isFound || typeof user?.shortUuid !== 'string' || !/^[\w-]+$/.test(user.shortUuid)) return null;

    // Как в Subscription Page, оставляем публичный домен и CUSTOM_SUB_PREFIX.
    const url = new URL(href);
    url.pathname = url.pathname.replace(/\/[^/]*\/?$/, '/' + user.shortUuid);
    const expires = new Date(user.expiresAt);
    const used = Number(user.trafficUsedBytes);
    const limit = Number(user.trafficLimitBytes);
    if (!Number.isFinite(expires.getTime()) || !Number.isFinite(used) || !Number.isFinite(limit)) return null;
    return {
      url: url.origin + url.pathname,
      status: user.userStatus ?? (user.isActive ? 'ACTIVE' : 'DISABLED'),
      expires, used, limit,
    };
  } catch {
    return null;
  }
}

export function formatTraffic(bytes: number) {
  const scale = bytes >= 1024 ** 3 ? 3 : bytes >= 1024 ** 2 ? 2 : bytes >= 1024 ? 1 : 0;
  const amount = (bytes / 1024 ** scale).toLocaleString('ru-RU', { maximumFractionDigits: 2 });
  return amount + ' ' + ['Б', 'КБ', 'МБ', 'ГБ'][scale];
}
