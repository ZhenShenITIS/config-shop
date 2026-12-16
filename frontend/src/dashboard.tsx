import { Alert, Badge, Button, Group, Loader, Paper, Progress, Stack, Text, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useQueryClient } from '@tanstack/react-query';
import { CalendarClock, Check, Copy, ExternalLink, History, LogOut, Send, Ticket, Wallet } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import {
  getGetRenewalOptionsQueryKey, logout, useGetDashboard, useGetSubscription, useIssueTelegramCode,
  type Dashboard, type RenewalRequest,
} from './api/generated/configShop';
import { ApiError, setSession, withSessionLock } from './api/http';
import { AuthCard, ErrorAlert } from './auth';
import { initialAccessId, loadRenewalDrafts, RenewalDialog, storeRenewalDrafts, type RenewalDraft } from './renewal';
import { Referrals } from './referrals';
import { PromoCodeAction } from './promo-code';
import { TopUpAction } from './top-up';
import { TrafficPurchaseAction } from './traffic-purchase';

const rubles = new Intl.NumberFormat('ru-RU', {
  style: 'currency', currency: 'RUB', maximumFractionDigits: 0,
});
const traffic = new Intl.NumberFormat('ru-RU', { maximumFractionDigits: 1 });
const date = new Intl.DateTimeFormat('ru-RU', { dateStyle: 'long', timeStyle: 'short' });

async function copy(value: string, success: string) {
  try {
    await navigator.clipboard.writeText(value);
    notifications.show({ message: success, color: 'teal' });
  } catch {
    notifications.show({ message: 'Не удалось скопировать. Проверьте доступ к буферу обмена.', color: 'red' });
  }
}

export function DashboardPage() {
  const dashboard = useGetDashboard({
    query: { refetchInterval: query => query.state.data?.mergeStatus === 'PENDING' ? 3000 : false },
  });

  return <div className="dashboard-section">
    <div className="site-inner page-section">
      {dashboard.isPending ? <Loader aria-label="Загружаем кабинет" />
        : dashboard.data ? <DashboardView key={dashboard.data.accountId} account={dashboard.data} />
          : <Stack align="flex-start">
              <ErrorAlert error={dashboard.error} />
              <Button variant="light" onClick={() => void dashboard.refetch()} loading={dashboard.isFetching}>Повторить</Button>
            </Stack>}
    </div>
  </div>;
}

function ActiveStatus({ children }: { children: string }) {
  return <Badge color="sky" variant="light" size="xl" w="9rem" fz="sm" fw={650} tt="none" mt="xs"
    leftSection={<Check size={16} aria-hidden="true" />}>{children}</Badge>;
}

function DashboardView({ account }: { account: Dashboard }) {
  const [search] = useSearchParams();
  const [drafts, setDrafts] = useState(() => loadRenewalDrafts(account.accountId));
  const draftsRef = useRef(drafts);
  const subscription = account.subscriptions[0];
  const merging = account.mergeStatus === 'PENDING' || account.mergeStatus === 'REVIEW';
  const purchaseTargets = subscription ? [subscription.id, initialAccessId] : [initialAccessId];
  const returning = purchaseTargets.find(id => search.has('topUp') && drafts[id]?.topUpId === search.get('topUp'));
  const [renewalId, setRenewalId] = useState(() => returning ? undefined : purchaseTargets.find(id => drafts[id]?.attempt));
  const [renewalTopUp, setRenewalTopUp] = useState<{ subscriptionId: string; amount: number }>();
  const [leaving, setLeaving] = useState(false);
  const queryClient = useQueryClient();
  const navigate = useNavigate();

  function saveDraft(id: string, draft: RenewalDraft) {
    const next = { ...draftsRef.current, [id]: draft };
    storeRenewalDrafts(account.accountId, next);
    draftsRef.current = next;
    setDrafts(next);
  }

  function showStorageError() {
    notifications.show({ color: 'red', message: 'Не удалось сохранить данные продления в браузере.' });
  }

  function openRenewal(id: string) {
    try {
      if (!draftsRef.current[id]) saveDraft(id, {});
      setRenewalId(id);
    } catch {
      showStorageError();
    }
  }

  function openRenewalTopUp(subscriptionId: string, days: RenewalRequest['days'], amount: number) {
    try {
      saveDraft(subscriptionId, { days });
      setRenewalId(undefined);
      setRenewalTopUp({ subscriptionId, amount });
    } catch {
      showStorageError();
    }
  }

  function attachTopUp(topUpId: string) {
    if (!renewalTopUp) return;
    const id = renewalTopUp.subscriptionId;
    try {
      saveDraft(id, { ...draftsRef.current[id], topUpId });
    } catch {
      showStorageError();
    }
  }

  function resumeAfterTopUp(topUpId: string) {
    const previous = purchaseTargets.find(id => draftsRef.current[id]?.topUpId === topUpId);
    if (!previous) return;
    const target = previous === initialAccessId && subscription ? subscription.id : previous;
    try {
      const days = draftsRef.current[previous].days;
      if (target !== previous) saveDraft(previous, {});
      saveDraft(target, { days });
    } catch {
      showStorageError();
    }
    void queryClient.invalidateQueries({ queryKey: getGetRenewalOptionsQueryKey(target) });
    setRenewalId(target);
  }

  async function signOut() {
    setLeaving(true);
    try {
      await withSessionLock(async () => {
        await logout({ headers: { 'X-CSRF-Protection': '1' } });
        setSession();
        queryClient.clear();
      });
      navigate('/', { replace: true });
    } catch (error) {
      notifications.show({ color: 'red', message: error instanceof ApiError ? error.message : 'Не удалось выйти.' });
    } finally {
      setLeaving(false);
    }
  }

  return <Stack gap="xl">
    <Group justify="space-between" align="flex-end">
      <div>
        <Title order={1} className="page-title">Личный <span>кабинет</span></Title>
        <Text c="dimmed" className="account-email">{account.email}</Text>
      </div>
      <Button variant="subtle" leftSection={<LogOut size={17} />} onClick={() => void signOut()} loading={leaving}>Выйти</Button>
    </Group>
    <div className="dashboard-grid">
      <Paper className="dashboard-card balance-card" withBorder radius="lg">
        <Wallet className="tile-icon" size={24} strokeWidth={1.75} aria-hidden="true" />
        <Title order={2} size="h4" mt="md">Баланс</Title>
        <Text className="balance-value">{rubles.format(account.balance)}</Text>
        <Group align="flex-end" gap="sm">
          <TopUpAction renewalAmount={renewalTopUp?.amount} onRenewalClose={() => setRenewalTopUp(undefined)}
            onRenewalCreated={attachTopUp} onConfirmed={resumeAfterTopUp} />
          <Button component={Link} to="/dashboard/history" variant="subtle" leftSection={<History size={17} />}>
            История операций
          </Button>
        </Group>
      </Paper>
      <Paper className="dashboard-card" withBorder radius="lg">
        <Send className="tile-icon" size={24} strokeWidth={1.75} aria-hidden="true" />
        <Title order={2} size="h4" mt="md">Telegram</Title>
        {account.telegramLinked
          ? <ActiveStatus>Подключён</ActiveStatus>
          : <Button component={Link} to="/link-telegram.html" variant="outline" mt="sm">Привязать Telegram</Button>}
      </Paper>
    </div>
    <Paper className="dashboard-card subscriptions-card" withBorder radius="lg">
      <Stack gap="lg">
        <Group gap="sm">
          <CalendarClock className="tile-icon" size={24} strokeWidth={1.75} aria-hidden="true" />
          <Title order={2} size="h3">Доступ к VPN</Title>
        </Group>
        {merging && (account.mergeStatus === 'REVIEW'
          ? <Alert color="yellow">Объединение подписок требует проверки. Обратитесь в поддержку.</Alert>
          : <Alert>Объединяем подписки. Срок и трафик обновятся автоматически.</Alert>)}
        {subscription
          ? <SubscriptionView key={subscription.id + account.mergeStatus} merging={merging}
              id={subscription.id} accountId={account.accountId} balance={account.balance}
              hasRenewal={Boolean(drafts[subscription.id]?.attempt)} renew={() => openRenewal(subscription.id)} />
          : <Stack align="flex-start" gap="sm">
              <Text c="dimmed">У вас пока нет доступа к VPN</Text>
              <Button disabled={merging} onClick={() => openRenewal(initialAccessId)}>
                {drafts[initialAccessId]?.attempt ? 'Проверить покупку' : 'Купить доступ'}
              </Button>
            </Stack>}
        {!merging && subscription && drafts[initialAccessId]?.attempt && (
          <Button variant="light" onClick={() => openRenewal(initialAccessId)}>Проверить первую покупку</Button>
        )}
      </Stack>
    </Paper>
    {!merging && <Paper component="section" className="dashboard-card" withBorder radius="lg" aria-labelledby="promo-title">
      <div className="promo-layout">
        <Group gap="sm">
          <Ticket className="tile-icon" size={24} aria-hidden="true" />
          <Title id="promo-title" order={2} size="h3">Промокод</Title>
        </Group>
        <PromoCodeAction subscriptionId={subscription?.id} />
      </div>
    </Paper>}
    <Referrals accountId={account.accountId} balance={account.balance} />
    {!merging && purchaseTargets.map(id => drafts[id] && (
      <RenewalDialog key={id} id={id} balance={account.balance} draft={drafts[id]}
        title={id === initialAccessId ? 'Покупка доступа' : 'Продление доступа'}
        opened={renewalId === id} onChange={draft => saveDraft(id, draft)} onClose={() => setRenewalId(undefined)}
        onTopUp={(days, amount) => openRenewalTopUp(id, days, amount)} />
    ))}
  </Stack>;
}

function SubscriptionView({ id, accountId, balance, hasRenewal, renew, merging }: {
  merging: boolean;
  id: string;
  accountId: string;
  balance: number;
  hasRenewal: boolean;
  renew: () => void;
}) {
  const subscription = useGetSubscription(id, { query: { refetchOnMount: 'always' } });
  const awaitingFirstActivation = subscription.data && Date.parse(subscription.data.expiresAt) === 0;
  const renewButton = <Button variant="light" onClick={renew}>
    {hasRenewal ? 'Проверить продление' : awaitingFirstActivation ? 'Купить доступ' : 'Продлить'}
  </Button>;
  if (subscription.isPending) return <Loader aria-label="Загружаем данные доступа" size="sm" />;
  if (!subscription.data) return <Stack align="flex-start">
    <ErrorAlert error={subscription.error} />
    <Group>
      <Button variant="light" onClick={() => void subscription.refetch()} loading={subscription.isFetching}>Повторить</Button>
      {!merging && hasRenewal && renewButton}
      <TrafficPurchaseAction id={id} accountId={accountId} balance={balance} canStart={false} />
    </Group>
  </Stack>;

  const { active, expiresAt, usedTrafficGb, trafficLimitGb, connectionUrl: link } = subscription.data;

  return <Stack gap="lg">
    <div className="subscription-stats">
      <div>
        <Text size="sm" c="dimmed">Срок действия</Text>
        {awaitingFirstActivation
          ? <Badge color="gray" variant="light" mt="xs">Доступ ещё не активирован</Badge>
          : <>
              <Text fw={600}>{date.format(new Date(expiresAt))}</Text>
              {active ? <ActiveStatus>Действует</ActiveStatus>
                : <Badge color="gray" variant="light" size="xl" mt="xs">Истёк</Badge>}
            </>}
      </div>
      <div>
        <Text size="sm" c="dimmed">Трафик</Text>
        <Text fw={600}>{traffic.format(usedTrafficGb)} ГБ {trafficLimitGb > 0
          ? 'из ' + traffic.format(trafficLimitGb) + ' ГБ' : '· безлимит'}</Text>
        {trafficLimitGb > 0 && <Progress mt="sm" value={Math.min(100, 100 * usedTrafficGb / trafficLimitGb)}
          aria-label="Использовано трафика" />}
      </div>
    </div>
    {!merging && <Group>{renewButton}<TrafficPurchaseAction id={id} accountId={accountId} balance={balance} /></Group>}
    {!awaitingFirstActivation && (link ? (
      <div className="connection-panel">
        <Stack gap="sm">
          <Title order={3} size="h4">Подключение</Title>
          <Text size="sm" c="dimmed">Откройте страницу подписки с инструкцией или скопируйте ссылку и добавьте её в VPN-клиент по URL</Text>
          <Group>
            <Button component="a" href={link} target="_blank" rel="noopener noreferrer" leftSection={<ExternalLink size={16} />}>
              Открыть инструкцию
            </Button>
            <Button variant="light" leftSection={<Copy size={16} />} onClick={() => void copy(link, 'Ссылка скопирована')}>Скопировать ссылку</Button>
          </Group>
        </Stack>
      </div>
    ) : <Alert color="yellow">Ссылка для подключения пока недоступна.</Alert>)}
  </Stack>;
}

export function TelegramPage() {
  const dashboard = useGetDashboard();
  const issue = useIssueTelegramCode();
  const expiresAt = issue.data?.expiresAt;
  const [expiredCode, setExpiredCode] = useState<string>();
  const [checking, setChecking] = useState(false);
  const navigate = useNavigate();
  const code = expiresAt && expiresAt !== expiredCode ? issue.data?.code : undefined;
  const linked = dashboard.data?.telegramLinked ||
    (issue.error instanceof ApiError && issue.error.code === 'telegram_already_linked');

  useEffect(() => {
    if (!expiresAt) return;
    const timer = window.setTimeout(() => setExpiredCode(expiresAt), Math.max(0, Date.parse(expiresAt) - Date.now()));
    return () => window.clearTimeout(timer);
  }, [expiresAt]);

  async function checkLink() {
    setChecking(true);
    try {
      const result = await dashboard.refetch();
      if (result.data?.telegramLinked) {
        navigate('/dashboard', { replace: true });
      } else if (!result.error) {
        notifications.show({ message: 'Привязка ещё не завершена. Проверьте код в боте.', color: 'yellow' });
      }
    } finally {
      setChecking(false);
    }
  }

  return <AuthCard title="Привязать Telegram" icon={Send}>
    {linked ? <Alert color="teal">Telegram уже подключён к этому аккаунту.</Alert> : (
      <>
        <Alert color="yellow">
          После привязки останется ссылка аккаунта с пополнениями. Если пополняли оба аккаунта или ни одного,
          останется ссылка старшего аккаунта. Срок и трафик сложатся только при пополнениях на обоих.
          Вторую ссылку нужно будет заменить на устройствах.
        </Alert>
        <Text>В личном чате с ботом выберите «Подключить сайт» и введите код. Код действует 5 минут</Text>
        <ErrorAlert error={issue.error ?? dashboard.error} />
        {code && <div className="link-code">
          <output aria-label="Код привязки" aria-live="polite">{code}</output>
          <Button variant="subtle" leftSection={<Copy size={16} />} onClick={() => void copy(code, 'Код скопирован')}>Скопировать</Button>
        </div>}
        {expiresAt === expiredCode && expiresAt && <Alert color="yellow">Срок кода истёк. Получите новый.</Alert>}
        <Button onClick={() => issue.mutate()} loading={issue.isPending}>{code ? 'Получить новый код' : 'Получить код'}</Button>
        <Button variant="light" onClick={() => void checkLink()} loading={checking}>Я ввёл код</Button>
      </>
    )}
    <Link to="/dashboard">Вернуться в кабинет</Link>
  </AuthCard>;
}
