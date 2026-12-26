import {
  Alert, Badge, Button, CopyButton, Group, Loader, Modal, NumberInput, Pagination, Paper, SegmentedControl,
  SimpleGrid, Stack, Tabs, Text, TextInput, Title,
} from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useQueryClient } from '@tanstack/react-query';
import { Check, Copy, Megaphone, MessageCircle, Plus, Search, Ticket, Users } from 'lucide-react';
import { useState } from 'react';
import { Link } from 'react-router';
import {
  getGetAdminAdvertisingCodesQueryKey, useCreateAdminAdvertisingCode, useGetAdminAdvertisingCodes,
  useGetDashboard, useSetAdminAdvertisingCodeStatus,
  getFindAdminAccountQueryKey, getGetAdminPromosQueryKey, useAdjustAdminAccountBalance, useCreateAdminPromo,
  useFindAdminAccount, useGetAdminAccountOperations, useGetAdminPromos, useGetAdminPromoUses, useGetMe,
  useSetAdminAccountDiscounts, useSetAdminPromoStatus, type AdminAccount, type AdminPromo,
} from './api/generated/configShop';
import { ApiError } from './api/http';
import { ErrorAlert } from './auth';
import { OperationRows } from './history';
import { AdminSupportChats, type ChatSelection } from './support-chat';
import './admin.css';

const money = new Intl.NumberFormat('ru-RU', { style: 'currency', currency: 'RUB', maximumFractionDigits: 0 });
const date = new Intl.DateTimeFormat('ru-RU', { dateStyle: 'medium', timeStyle: 'short' });
type Numeric = number | string;

function PageNav({ page, total, onChange }: { page: number; total?: number; onChange: (page: number) => void }) {
  if ((total ?? 0) <= 1) return null;
  return <Pagination size="sm" siblings={0} value={page + 1} total={total ?? 1}
    onChange={value => onChange(value - 1)} aria-label="Страницы" />;
}

export function AdminPage() {
  const profile = useGetMe({ query: { staleTime: 0 } });
  const [tab, setTab] = useState('accounts');
  const [query, setQuery] = useState('');
  const [input, setInput] = useState('');
  const [selectedChat, setSelectedChat] = useState<ChatSelection>();

  function openChat(chat: ChatSelection) {
    setSelectedChat(chat);
    setTab('chats');
  }

  function openAccount(id: string) {
    setInput(id);
    setQuery(id);
    setTab('accounts');
  }

  return <section className="dashboard-section">
    <Stack className={`site-inner page-section${tab === 'chats' ? ' admin-chats-page' : ''}`} gap="lg">
      <Title order={1} className="page-title">Админка</Title>
      {profile.isPending ? <Loader size="sm" aria-label="Проверяем права доступа" />
        : profile.isError ? <Stack align="flex-start"><ErrorAlert error={profile.error} />
          <Button variant="light" onClick={() => void profile.refetch()}>Повторить</Button></Stack>
        : !profile.data?.admin ? <Alert color="red" title="Нет доступа">
          <Button component={Link} to="/dashboard" variant="subtle">В личный кабинет</Button>
        </Alert> : <Tabs value={tab} onChange={value => value && setTab(value)} keepMounted={false}>
          <Tabs.List className="admin-tabs" mb="lg">
            <Tabs.Tab value="accounts" leftSection={<Users size={17} />}>Аккаунты</Tabs.Tab>
            <Tabs.Tab value="chats" leftSection={<MessageCircle size={17} />}>Чаты</Tabs.Tab>
            <Tabs.Tab value="promos" leftSection={<Ticket size={17} />}>Промокоды</Tabs.Tab>
            <Tabs.Tab value="advertising" leftSection={<Megaphone size={17} />}>Реклама</Tabs.Tab>
          </Tabs.List>
          <Tabs.Panel value="accounts">
            <Stack gap="lg">
              <Paper className="dashboard-card" withBorder>
                <form onSubmit={event => {
                  event.preventDefault();
                  setQuery(input.trim());
                }}>
                  <Group align="end">
                    <TextInput label="Найти аккаунт" placeholder="Email, Telegram ID или ID аккаунта"
                      value={input} onChange={event => setInput(event.currentTarget.value)}
                      maxLength={320} style={{ flex: '1 1 240px' }} />
                    <Button type="submit" disabled={!input.trim()} leftSection={<Search size={16} />}>Найти</Button>
                  </Group>
                </form>
              </Paper>
              {query && <AccountResult key={query} query={query} openChat={openChat} />}
            </Stack>
          </Tabs.Panel>
          <Tabs.Panel value="chats">
            <AdminSupportChats selected={selectedChat} onSelect={setSelectedChat} onOpenAccount={openAccount} />
          </Tabs.Panel>
          <Tabs.Panel value="promos"><Promos openAccount={openAccount} /></Tabs.Panel>
          <Tabs.Panel value="advertising"><Advertising /></Tabs.Panel>
        </Tabs>}
    </Stack>
  </section>;
}

function AccountResult({ query, openChat }: { query: string; openChat: (chat: ChatSelection) => void }) {
  const client = useQueryClient();
  const result = useFindAdminAccount({ query }, { query: { staleTime: 0 } });
  const account = result.data;
  const [page, setPage] = useState(0);
  const history = useGetAdminAccountOperations(account?.id ?? '', { page }, { query: { enabled: !!account?.id } });
  if (result.isPending) return <Loader size="sm" aria-label="Ищем аккаунт" />;
  if (result.isError) return <ErrorAlert error={result.error} />;
  if (!account) return null;
  const { email } = account;

  function update(details: AdminAccount) {
    client.setQueryData(getFindAdminAccountQueryKey({ query }), details);
    void client.invalidateQueries({ queryKey: history.queryKey });
  }

  return <>
    <Paper className="dashboard-card" withBorder>
      <Stack gap={4}>
        <Title order={2} className="account-email">{account.email ?? 'Аккаунт Telegram'}</Title>
        <Text size="sm" c="dimmed" className="admin-identifier">ID аккаунта {account.id}</Text>
        {account.telegramIds.length > 0 && <Text size="sm" className="admin-identifier">
          Telegram ID {account.telegramIds.join(', ')}
        </Text>}
        {email && <Button variant="light" size="sm" mt="xs" w="fit-content" leftSection={<MessageCircle size={17} />}
          onClick={() => openChat({ accountId: account.id, email })}>Открыть чат</Button>}
      </Stack>
    </Paper>
    <SimpleGrid cols={{ base: 1, sm: 2 }} spacing="lg">
      <BalanceEditor key={account.id} account={account} onUpdate={update} refresh={() => void result.refetch()} />
      <DiscountEditor key={account.id} account={account} onUpdate={update} />
    </SimpleGrid>
    <Paper className="dashboard-card" withBorder>
      <Stack>
        <Title order={3}>История операций</Title>
        {history.isPending ? <Loader size="sm" aria-label="Загружаем операции" />
          : history.isError ? <ErrorAlert error={history.error} />
          : history.data?.items.length ? <OperationRows items={history.data.items} />
          : <Text c="dimmed">Операций пока нет</Text>}
        <PageNav page={page} total={history.data?.totalPages} onChange={setPage} />
      </Stack>
    </Paper>
  </>;
}

function BalanceEditor({ account, onUpdate, refresh }: {
  account: AdminAccount; onUpdate: (details: AdminAccount) => void; refresh: () => void;
}) {
  const [direction, setDirection] = useState('credit');
  const [amount, setAmount] = useState<Numeric>('');
  const [confirmation, setConfirmation] = useState<{ amount: number; expectedBalance: number }>();
  const mutation = useAdjustAdminAccountBalance();
  const valid = typeof amount === 'number' && Number.isSafeInteger(amount) && amount > 0;

  function apply() {
    if (!confirmation) return;
    mutation.mutate({ id: account.id, data: confirmation }, {
      onSuccess: details => {
        onUpdate(details);
        setConfirmation(undefined);
        setAmount('');
        notifications.show({ message: 'Баланс обновлён', color: 'teal' });
      },
      onError: error => {
        setConfirmation(undefined);
        if (error instanceof ApiError && error.status === 409) refresh();
      },
    });
  }

  return <Paper className="dashboard-card balance-card" withBorder>
    <form onSubmit={event => {
      event.preventDefault();
      if (valid) setConfirmation({ amount: direction === 'credit' ? amount : -amount, expectedBalance: account.balance });
    }}>
      <Stack>
        <Title order={3}>Баланс</Title>
        <Text className="balance-value">{money.format(account.balance)}</Text>
        <SegmentedControl aria-label="Действие с балансом" value={direction} onChange={setDirection}
          data={[{ label: 'Начислить', value: 'credit' }, { label: 'Списать', value: 'debit' }]} />
        <NumberInput label="Сумма, ₽" value={amount} onChange={setAmount} min={1} allowDecimal={false} required />
        <ErrorAlert error={mutation.error} />
        <Button type="submit" disabled={!valid}>Проверить операцию</Button>
      </Stack>
    </form>
    <Modal title="Подтвердить корректировку" opened={!!confirmation} onClose={() => {
      if (!mutation.isPending) setConfirmation(undefined);
    }}>
      {confirmation && <Stack>
        <Text>{confirmation.amount > 0 ? 'Начислить' : 'Списать'} {money.format(Math.abs(confirmation.amount))}</Text>
        <Text size="sm" className="admin-identifier">{account.email ?? account.id}</Text>
        <Text>Баланс {money.format(confirmation.expectedBalance)} → {money.format(confirmation.expectedBalance + confirmation.amount)}</Text>
        <Group justify="flex-end">
          <Button variant="default" disabled={mutation.isPending} onClick={() => setConfirmation(undefined)}>Отмена</Button>
          <Button loading={mutation.isPending} onClick={apply}>Подтвердить</Button>
        </Group>
      </Stack>}
    </Modal>
  </Paper>;
}

function DiscountEditor({ account, onUpdate }: { account: AdminAccount; onUpdate: (details: AdminAccount) => void }) {
  const [access, setAccess] = useState<Numeric>(account.accessDiscount);
  const [traffic, setTraffic] = useState<Numeric>(account.trafficDiscount);
  const mutation = useSetAdminAccountDiscounts();
  const valid = typeof access === 'number' && typeof traffic === 'number' && access >= 0 && access < 100
    && traffic >= 0 && traffic < 100;
  return <Paper className="dashboard-card" withBorder>
    <form onSubmit={event => {
      event.preventDefault();
      if (valid) mutation.mutate({ id: account.id, data: { accessDiscount: access, trafficDiscount: traffic } }, {
        onSuccess: details => {
          onUpdate(details);
          notifications.show({ message: 'Скидки сохранены', color: 'teal' });
        },
      });
    }}>
      <Stack>
        <Title order={3}>Персональные скидки</Title>
        <NumberInput label="Доступ, %" value={access} onChange={setAccess} min={0} max={99.9999} decimalScale={4}
          decimalSeparator="," required />
        <NumberInput label="Трафик обходов, %" value={traffic} onChange={setTraffic} min={0} max={99.9999}
          decimalScale={4} decimalSeparator="," required />
        <ErrorAlert error={mutation.error} />
        <Button type="submit" disabled={!valid} loading={mutation.isPending}>Сохранить скидки</Button>
      </Stack>
    </form>
  </Paper>;
}

function Promos({ openAccount }: { openAccount: (id: string) => void }) {
  const [page, setPage] = useState(0);
  const [selected, setSelected] = useState<AdminPromo>();
  const [creating, setCreating] = useState(false);
  const client = useQueryClient();
  const promos = useGetAdminPromos({ page });
  const status = useSetAdminPromoStatus();
  const refresh = () => void client.invalidateQueries({ queryKey: getGetAdminPromosQueryKey() });

  return <Paper className="dashboard-card" withBorder>
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Промокоды</Title>
        <Button onClick={() => setCreating(true)}>Создать промокод</Button>
      </Group>
      <ErrorAlert error={status.error} />
      {promos.isPending ? <Loader size="sm" aria-label="Загружаем промокоды" />
        : promos.isError ? <ErrorAlert error={promos.error} />
        : promos.data?.items.length ? <ul className="history-list" role="list">
          {promos.data.items.map(promo => {
            const expired = !!promo.expiresAt && Date.parse(promo.expiresAt) <= Date.now();
            return <li className="history-row admin-promo-row" key={promo.id}>
              <div>
                <Group gap="xs">
                  <Text fw={800}>{promo.code}</Text>
                  <Badge color={!promo.enabled || expired ? 'gray' : 'teal'} variant="light">
                    {!promo.enabled ? 'Отключён' : expired ? 'Истёк' : 'Активен'}
                  </Badge>
                </Group>
                <Text size="sm">{promo.days ? `${promo.days} дн. доступа` : money.format(promo.amount ?? 0)}</Text>
                {promo.expiresAt && <Text size="sm" c="dimmed">До {date.format(new Date(promo.expiresAt))}</Text>}
              </div>
              <Group gap="xs">
                <Button variant="light" size="compact-sm" onClick={() => setSelected(promo)}>
                  Активации {promo.currentUses}{promo.maxUses ? ` / ${promo.maxUses}` : ''}
                </Button>
                <Button variant="subtle" size="compact-sm" color={promo.enabled ? 'red' : undefined}
                  disabled={status.isPending} onClick={() => status.mutate({ id: promo.id, data: { enabled: !promo.enabled } },
                    { onSuccess: refresh })}>{promo.enabled ? 'Отключить' : 'Включить'}</Button>
              </Group>
            </li>;
          })}
        </ul> : <Text c="dimmed">Промокодов пока нет</Text>}
      <PageNav page={page} total={promos.data?.totalPages} onChange={setPage} />
    </Stack>
    {creating && <CreatePromo onClose={() => setCreating(false)} onCreated={() => {
      setPage(0);
      refresh();
      setCreating(false);
    }} />}
    {selected && <PromoUses promo={selected} onClose={() => setSelected(undefined)} openAccount={openAccount} />}
  </Paper>;
}

function CreatePromo({ onClose, onCreated }: { onClose: () => void; onCreated: () => void }) {
  const [code, setCode] = useState('');
  const [type, setType] = useState('amount');
  const [value, setValue] = useState<Numeric>('');
  const [maxUses, setMaxUses] = useState<Numeric>('');
  const [expiry, setExpiry] = useState('');
  const mutation = useCreateAdminPromo();
  const valid = typeof value === 'number' && Number.isSafeInteger(value) && value > 0;
  return <Modal title="Новый промокод" opened onClose={() => { if (!mutation.isPending) onClose(); }}>
    <form onSubmit={event => {
      event.preventDefault();
      if (!valid) return;
      mutation.mutate({ data: {
        code: code.trim(),
        ...(type === 'amount' ? { amount: value } : { days: value }),
        maxUses: typeof maxUses === 'number' ? maxUses : undefined,
        expiresAt: expiry ? new Date(expiry).toISOString() : undefined,
      } }, { onSuccess: onCreated });
    }}>
      <Stack>
        <TextInput label="Код" value={code} onChange={event => setCode(event.currentTarget.value)}
          minLength={3} maxLength={20} autoComplete="off" required />
        <SegmentedControl aria-label="Тип промокода" value={type} onChange={setType}
          data={[{ value: 'amount', label: 'На баланс' }, { value: 'days', label: 'На дни доступа' }]} />
        <NumberInput label={type === 'amount' ? 'Сумма, ₽' : 'Количество дней'} min={1}
          max={type === 'days' ? 2147483647 : Number.MAX_SAFE_INTEGER} allowDecimal={false}
          value={value} onChange={setValue} required />
        <NumberInput label="Лимит активаций" placeholder="Без лимита" min={1} max={2147483647} allowDecimal={false}
          value={maxUses} onChange={setMaxUses} />
        <TextInput label="Действует до" type="datetime-local" value={expiry}
          onChange={event => setExpiry(event.currentTarget.value)} />
        <ErrorAlert error={mutation.error} />
        <Button type="submit" loading={mutation.isPending} disabled={!valid}>Создать</Button>
      </Stack>
    </form>
  </Modal>;
}

function PromoUses({ promo, onClose, openAccount }: { promo: AdminPromo; onClose: () => void; openAccount: (id: string) => void }) {
  const [page, setPage] = useState(0);
  const uses = useGetAdminPromoUses(promo.id, { page });
  return <Modal title={`Активации ${promo.code}`} opened onClose={onClose}>
    <Stack>
      {uses.isPending ? <Loader size="sm" aria-label="Загружаем активации" />
        : uses.isError ? <ErrorAlert error={uses.error} />
        : uses.data?.items.length ? <ul className="history-list" role="list">
          {uses.data.items.map(use => <li className="history-row admin-promo-row" key={use.accountId}>
            <button type="button" className="admin-account-link" onClick={() => { onClose(); openAccount(use.accountId); }}>
              {use.accountId}
            </button>
            <Text size="sm">{date.format(new Date(use.createdAt))}</Text>
          </li>)}
        </ul> : <Text c="dimmed">Активаций пока нет</Text>}
      <PageNav page={page} total={uses.data?.totalPages} onChange={setPage} />
    </Stack>
  </Modal>;
}

function Advertising() {
  const [page, setPage] = useState(0);
  const [creating, setCreating] = useState(false);
  const client = useQueryClient();
  const codes = useGetAdminAdvertisingCodes({ page }, { query: { staleTime: 0 } });
  const status = useSetAdminAdvertisingCodeStatus();
  const botUrl = useGetDashboard().data?.telegramBotUrl;
  const refresh = () => client.invalidateQueries({ queryKey: getGetAdminAdvertisingCodesQueryKey() });

  return <Paper className="dashboard-card" withBorder>
    <Stack>
      <Group justify="space-between">
        <Title order={2}>Рекламные промокоды</Title>
        <Button leftSection={<Plus size={16} />} onClick={() => setCreating(true)}>Создать код</Button>
      </Group>
      <Text size="sm" c="dimmed">
        Создайте код для каждого размещения. Считаем одну активацию на аккаунт.
      </Text>
      <ErrorAlert error={status.error} />
      {codes.isPending ? <Loader size="sm" aria-label="Загружаем рекламные коды" />
        : codes.isError ? <ErrorAlert error={codes.error} />
        : codes.data?.items.length ? <ul className="history-list" role="list">
          {codes.data.items.map(ad => <li className="history-row advertising-row" key={ad.id}>
            <div className="admin-identifier">
              <Group gap="xs">
                <Text fw={800}>{ad.code}</Text>
                <Badge color={ad.enabled ? 'teal' : 'gray'} variant="light">
                  {ad.enabled ? 'Активен' : 'Отключён'}
                </Badge>
              </Group>
              {ad.description && <Text size="sm" c="dimmed">{ad.description}</Text>}
            </div>
            <Stack gap={0} align="flex-end">
              <Text fw={800} size="lg">{ad.activations.toLocaleString('ru-RU')}</Text>
              <Text size="xs" c="dimmed">Активаций</Text>
            </Stack>
            <Group gap="xs" className="advertising-actions">
              <CopyAdLink label="Сайт" url={window.location.origin + '/?ref=' + encodeURIComponent(ad.code)} />
              {botUrl && <CopyAdLink label="Telegram" url={botUrl + '?start=' + encodeURIComponent(ad.code)} />}
              <Button variant="subtle" size="compact-sm" color={ad.enabled ? 'red' : undefined}
                disabled={status.isPending} onClick={() => status.mutate({ id: ad.id, data: { enabled: !ad.enabled } },
                  { onSuccess: refresh })}>{ad.enabled ? 'Отключить' : 'Включить'}</Button>
            </Group>
          </li>)}
        </ul> : <Text c="dimmed">Рекламных кодов пока нет</Text>}
      <PageNav page={page} total={codes.data?.totalPages} onChange={setPage} />
    </Stack>
    {creating && <CreateAdvertisingCode onClose={() => setCreating(false)} onCreated={() => {
      setCreating(false);
      setPage(0);
      void refresh();
    }} />}
  </Paper>;
}

function CopyAdLink({ label, url }: { label: string; url: string }) {
  return <CopyButton value={url}>
    {({ copied, copy }) => <Button variant="light" size="compact-sm" color={copied ? 'teal' : undefined}
      aria-label={`Скопировать ссылку (${label})`} onClick={copy}
      leftSection={copied ? <Check size={15} /> : <Copy size={15} />}>{label}</Button>}
  </CopyButton>;
}

function CreateAdvertisingCode({ onClose, onCreated }: { onClose: () => void; onCreated: () => void }) {
  const [code, setCode] = useState('');
  const [description, setDescription] = useState('');
  const create = useCreateAdminAdvertisingCode();
  return <Modal title="Новый рекламный код" opened onClose={() => { if (!create.isPending) onClose(); }}>
    <form onSubmit={event => {
      event.preventDefault();
      create.mutate({ data: { code: code.trim(), description: description.trim() || undefined } }, { onSuccess: onCreated });
    }}>
      <Stack>
        <Text size="sm">
          Код добавит 15 дней доступа. После активации пользователь не сможет стать чьим-либо рефералом
          или применить другой рекламный код.
        </Text>
        <TextInput label="Промокод" description="От 3 до 20 символов. Латинские буквы, цифры, дефис и подчёркивание"
          placeholder="NEWS" autoComplete="off" required maxLength={20} pattern="[a-zA-Z0-9_\-]{3,20}"
          value={code} onChange={event => setCode(event.currentTarget.value)} />
        <TextInput label="Размещение" placeholder="Например, пост в Telegram-канале" maxLength={255}
          value={description} onChange={event => setDescription(event.currentTarget.value)} />
        <ErrorAlert error={create.error} />
        <Button type="submit" loading={create.isPending}>Создать код</Button>
      </Stack>
    </form>
  </Modal>;
}
