import { ActionIcon, Alert, Badge, Button, Group, Loader, Modal, Paper, Progress, Stack, Text, Title } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useQueryClient } from '@tanstack/react-query';
import { ArrowUpRight, CalendarClock, Check, Copy, History, LogOut, RefreshCw, Send, Ticket, Wallet } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import {
  getGetRenewalOptionsQueryKey, getGetSubscriptionQueryKey, logout, useGetDashboard, useIssueTelegramCode,
  useReissueSubscriptionLink,
  type Dashboard, type RenewalRequest,
} from './api/generated/configShop';
import { ApiError, setSession, withSessionLock } from './api/http';
import { AuthCard, ErrorAlert } from './auth';
import { initialAccessId, loadRenewalDrafts, RenewalDialog, storeRenewalDrafts, type RenewalDraft } from './renewal';
import { Referrals } from './referrals';
import { PromoCodeAction } from './promo-code';
import { InstructionButton, useSubscriptionConnection } from './subscription-instructions';
import { TopUpAction } from './top-up';
import { TrafficPurchaseAction } from './traffic-purchase';
import { TrafficNote } from './traffic-note';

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
          ? <Stack gap="sm" align="flex-start">
              <ActiveStatus>Подключён</ActiveStatus>
              {account.telegramBotUrl && <TelegramBotButton url={account.telegramBotUrl} variant="outline" />}
            </Stack>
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
          : <Alert>Объединяем подписки. Данные обновятся автоматически.</Alert>)}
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
  const { subscription, awaitingFirstActivation } = useSubscriptionConnection(id);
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

  const { active, expiresAt, usedTrafficGb, trafficLimitGb, connectionUrl: link, linkVersion } = subscription.data;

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
        <Text size="sm" c="dimmed">Трафик обходов</Text>
        <Text fw={600}>{traffic.format(usedTrafficGb)} ГБ {trafficLimitGb > 0
          ? 'из ' + traffic.format(trafficLimitGb) + ' ГБ' : '· безлимит'}</Text>
        {trafficLimitGb > 0 && <Progress mt="sm" value={Math.min(100, 100 * usedTrafficGb / trafficLimitGb)}
          aria-label="Использовано трафика обходов" />}
      </div>
    </div>
    <TrafficNote />
    {!merging && <Group>{renewButton}<TrafficPurchaseAction id={id} accountId={accountId} balance={balance} /></Group>}
    {!awaitingFirstActivation && (link ? (
      <div className="connection-panel">
        <Stack gap="sm">
          <Title order={3} size="h4">Подключение</Title>
          <Group>
            <InstructionButton url={link}>Открыть инструкцию</InstructionButton>
            <Button variant="light" leftSection={<Copy size={16} />} onClick={() => void copy(link, 'Ссылка скопирована')}>Скопировать ссылку</Button>
            {!merging && linkVersion && <ReissueLinkButton key={linkVersion} id={id} linkVersion={linkVersion} />}
          </Group>
        </Stack>
      </div>
    ) : <Alert color="yellow">Ссылка для подключения пока недоступна.</Alert>)}
  </Stack>;
}

function ReissueLinkButton({ id, linkVersion }: { id: string; linkVersion: string }) {
  const [opened, setOpened] = useState(false);
  const client = useQueryClient();
  const queryKey = getGetSubscriptionQueryKey(id);
  const reissue = useReissueSubscriptionLink({
    mutation: {
      onSuccess: async details => {
        await client.cancelQueries({ queryKey });
        client.setQueryData(queryKey, details);
        notifications.show({ color: 'teal', message: 'Ссылка перевыпущена. Добавьте её на все свои устройства.' });
      },
      onError: async error => {
        notifications.show({ color: 'red', message: error instanceof ApiError
          ? error.message : 'Не удалось подтвердить перевыпуск. Проверьте текущую ссылку.' });
        await client.invalidateQueries({ queryKey });
      },
      onSettled: () => setOpened(false),
    },
  });

  return <>
    <Button variant="subtle" leftSection={<RefreshCw size={16} />} onClick={() => setOpened(true)}>
      Перевыпустить ссылку
    </Button>
    <Modal opened={opened} onClose={() => !reissue.isPending && setOpened(false)} centered
      title="Перевыпустить ссылку на подписку?" withCloseButton={!reissue.isPending}>
      <Stack>
        <Text>Старая ссылка и подключения по ней перестанут работать. На всех своих устройствах нужно будет
          добавить новую ссылку. Срок подписки и остаток трафика сохранятся.</Text>
        <Group justify="flex-end">
          <Button variant="default" disabled={reissue.isPending} onClick={() => setOpened(false)}>Отмена</Button>
          <Button loading={reissue.isPending} onClick={() => reissue.mutate({ id, data: { linkVersion } })}>
            Перевыпустить
          </Button>
        </Group>
      </Stack>
    </Modal>
  </>;
}

function TelegramBotButton({ url, variant }: { url: string; variant?: 'outline' | 'filled' }) {
  return <Button component="a" href={url} target="_blank" rel="noopener noreferrer" variant={variant}
    rightSection={<ArrowUpRight size={18} aria-hidden="true" />}>
    Открыть бота
  </Button>;
}

function TelegramLinkSteps({ botUrl }: { botUrl?: string | null }) {
  return <ol className="telegram-steps">
    <li>
      <strong>Откройте бота Crump</strong>
      <Text size="sm">Нажмите «Запустить» или отправьте /start. При первом входе примите условия.</Text>
      {botUrl && <TelegramBotButton url={botUrl} />}
    </li>
    <li>
      <strong>Получите код на сайте</strong>
      <Text size="sm">В меню бота нажмите «Подключить сайт». Затем вернитесь сюда за кодом.</Text>
    </li>
  </ol>;
}

function TelegramMergeDetails() {
  return <details className="telegram-merge">
    <summary>Какая ссылка на VPN останется?</summary>
    <Text size="sm">Если вы пополняли только один аккаунт, сохранится его ссылка. В остальных случаях
      останется ссылка аккаунта, который вы создали раньше.</Text>
    <Text size="sm">Сроки подписок сложатся, только если вы пополняли оба аккаунта.</Text>
    <Text size="sm">На устройствах со второй ссылкой замените её на ссылку из личного кабинета.</Text>
  </details>;
}

export function TelegramPage() {
  const dashboard = useGetDashboard({ query: { staleTime: 0 } });
  const issue = useIssueTelegramCode({
    mutation: { onError: error => {
      if (error.code === 'telegram_already_linked') void dashboard.refetch();
    } },
  });
  const expiresAt = issue.data?.expiresAt;
  const [expiredCode, setExpiredCode] = useState<string>();
  const code = expiresAt && expiresAt !== expiredCode ? issue.data?.code : undefined;
  const linked = dashboard.data?.telegramLinked || issue.error?.code === 'telegram_already_linked';
  const botUrl = dashboard.data?.telegramBotUrl;

  useEffect(() => {
    if (!expiresAt) return;
    const timer = window.setTimeout(() => setExpiredCode(expiresAt), Math.max(0, Date.parse(expiresAt) - Date.now()));
    return () => window.clearTimeout(timer);
  }, [expiresAt]);

  async function checkLink() {
    const result = await dashboard.refetch();
    if (!result.error && !result.data?.telegramLinked) {
      notifications.show({ message: 'Telegram ещё не подключён. Отправьте код боту и проверьте снова.', color: 'yellow' });
    }
  }

  if (linked) {
    return <AuthCard centered title="Telegram подключён" icon={Check}>
      <Text role="status">Теперь вы можете управлять подпиской и на сайте, и в боте.</Text>
      <Stack gap="xs">
        <Button component={Link} to="/dashboard">Вернуться в кабинет</Button>
        {botUrl && <TelegramBotButton url={botUrl} variant="outline" />}
      </Stack>
    </AuthCard>;
  }

  if (!dashboard.data) {
    return <AuthCard centered title="Привязать Telegram" icon={Send}>
      {dashboard.isPending ? <Loader mx="auto" aria-label="Проверяем привязку" /> : <>
        <ErrorAlert error={dashboard.error} />
        <Button onClick={() => void dashboard.refetch()} loading={dashboard.isFetching}>Повторить</Button>
      </>}
      <Button component={Link} to="/dashboard" variant="outline">Вернуться в кабинет</Button>
    </AuthCard>;
  }

  return <AuthCard centered title={code ? 'Отправьте код боту' : 'Привязать Telegram'} icon={Send}>
    {code ? <>
      <Text>В меню бота выберите «Подключить сайт» и отправьте код в личный чат с ботом.</Text>
      <div className="link-code">
        <output aria-label="Код привязки" aria-live="polite">{code}</output>
        <ActionIcon size={44} radius="xl" variant="light" aria-label="Скопировать код" title="Скопировать код"
          onClick={() => void copy(code, 'Код скопирован')}><Copy size={20} /></ActionIcon>
        <ActionIcon size={44} radius="xl" variant="subtle" aria-label="Получить новый код" title="Получить новый код"
          onClick={() => issue.mutate()}><RefreshCw size={18} /></ActionIcon>
      </div>
      <Text size="sm">Код действует 5 минут. Никому его не пересылайте.</Text>
    </> : expiresAt
      ? <Text role="status">Срок действия кода истёк. Если вы ещё не отправили его боту, получите новый.</Text>
      : <TelegramLinkSteps botUrl={botUrl} />}
    <ErrorAlert error={issue.error ?? dashboard.error} />
    <Stack gap="xs">
      {code && botUrl && <TelegramBotButton url={botUrl} />}
      {!code && <Button variant={expiresAt ? 'filled' : 'light'} onClick={() => issue.mutate()} loading={issue.isPending}>
        {expiresAt ? 'Получить новый код' : 'Получить код'}
      </Button>}
      {expiresAt && <Button variant="light" onClick={() => void checkLink()} loading={dashboard.isFetching}>
        Проверить привязку
      </Button>}
    </Stack>
    <TelegramMergeDetails />
    <Button component={Link} to="/dashboard" variant="outline">Вернуться в кабинет</Button>
  </AuthCard>;
}
