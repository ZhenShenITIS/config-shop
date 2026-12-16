import {
  Alert, Button, CopyButton, Divider, Group, Loader, Modal, NumberInput, Paper,
  SimpleGrid, Stack, Table, Text, TextInput, Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { notifications } from '@mantine/notifications';
import { useQueryClient } from '@tanstack/react-query';
import { Check, Copy, Plus, UsersRound } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router';
import {
  getGetDashboardQueryKey, getGetOperationsQueryKey, getGetPendingWithdrawalsQueryKey, getGetReferralsQueryKey,
  useCreateReferralCode, useCreateWithdrawal, useGetPendingWithdrawals, useGetReferrals,
  type CreateWithdrawalBody, type ReferralOverview,
} from './api/generated/configShop';
import { ErrorAlert } from './auth';
import { ApiError } from './api/http';

const money = new Intl.NumberFormat('ru-RU', { style: 'currency', currency: 'RUB', maximumFractionDigits: 0 });
const date = new Intl.DateTimeFormat('ru-RU', { dateStyle: 'medium', timeStyle: 'short' });
const pendingFilter = { status: 'IN_PROGRESS' } as const;

export function Referrals({ accountId, balance }: { accountId: string; balance: number }) {
  const client = useQueryClient();
  const previousBalance = useRef(balance);
  useEffect(() => {
    if (previousBalance.current !== balance) {
      previousBalance.current = balance;
      void client.invalidateQueries({ queryKey: getGetReferralsQueryKey() });
    }
  }, [balance, client]);
  const overview = useGetReferrals({ query: { refetchOnMount: 'always', refetchOnWindowFocus: 'always' } });
  return <Paper className="dashboard-card" withBorder radius="lg">
    <Stack gap="lg">
      <Group gap="sm">
        <UsersRound size={24} className="tile-icon" aria-hidden="true" />
        <Title order={2} size="h3">Реферальная программа</Title>
      </Group>
      {overview.isPending && <Loader size="sm" aria-label="Загружаем статистику" />}
      <ErrorAlert error={overview.error} />
      {overview.data && <>
        <SimpleGrid cols={{ base: 1, md: 2 }} spacing="xl">
          <Stack gap="sm">
            <Text>Пригласите друзей по ссылке. Они получат 20 дней доступа при регистрации,
              а вы — процент с каждого пополнения баланса</Text>
            <Table.ScrollContainer className="referral-stats" minWidth={0} type="native">
              <Table fz={{ base: 'xs', xs: 'sm' }} verticalSpacing="sm">
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th>Уровень</Table.Th>
                    <Table.Th ta="right">Процент</Table.Th>
                    <Table.Th ta="right">Рефералы</Table.Th>
                    <Table.Th ta="right">Заработано</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {overview.data.levels.map(row => <Table.Tr key={row.level}>
                    <Table.Td>{row.level}</Table.Td>
                    <Table.Td ta="right">{row.percentage}%</Table.Td>
                    <Table.Td ta="right">{row.count}</Table.Td>
                    <Table.Td ta="right" fw={700}>{money.format(row.earned)}</Table.Td>
                  </Table.Tr>)}
                </Table.Tbody>
              </Table>
            </Table.ScrollContainer>
          </Stack>
          <Withdrawals accountId={accountId} overview={overview.data} />
        </SimpleGrid>
        <Divider />
        <InvitationCodes codes={overview.data.codes} />
      </>}
    </Stack>
  </Paper>;
}

function InvitationCodes({ codes }: Pick<ReferralOverview, 'codes'>) {
  const client = useQueryClient();
  const [opened, setOpened] = useState(false);
  const create = useCreateReferralCode();
  const form = useForm({
    initialValues: { code: '' },
    validate: { code: value => /^[a-zA-Z0-9_-]{3,20}$/.test(value.trim()) ? null : 'Проверьте формат кода.' },
  });
  return <Stack gap="sm">
    <Group justify="space-between">
      <Title order={3} size="h4">Мои промокоды</Title>
      {codes.length < 10 && <Button variant="light" leftSection={<Plus size={16} />} onClick={() => setOpened(true)}>
        Создать код
      </Button>}
    </Group>
    {codes.map(({ code, activations }) => <Group key={code} justify="space-between" gap="xs">
      <div style={{ minWidth: 0 }}>
        <Text fw={700} style={{ overflowWrap: 'anywhere' }}>{code}</Text>
        <Text size="sm" c="dimmed">Активаций — {activations}</Text>
      </div>
      <CopyButton value={window.location.origin + '/register?ref=' + encodeURIComponent(code)}>
        {({ copied, copy }) => <Button variant="subtle" color={copied ? 'teal' : undefined}
          leftSection={copied ? <Check size={16} /> : <Copy size={16} />} onClick={copy}>
          {copied ? 'Ссылка скопирована' : 'Копировать ссылку'}
        </Button>}
      </CopyButton>
    </Group>)}
    <Modal title="Создать промокод" opened={opened} onClose={() => setOpened(false)} centered>
      <form onSubmit={form.onSubmit(({ code }) => create.mutate({ data: { code: code.trim() } }, {
        onSuccess: () => {
          void client.invalidateQueries({ queryKey: getGetReferralsQueryKey() });
          form.reset();
          setOpened(false);
        },
      }))}>
        <Stack>
          <TextInput label="Промокод" description="От 3 до 20 символов. Латинские буквы, цифры, дефис и подчёркивание"
            placeholder="FRIENDS" maxLength={20} required {...form.getInputProps('code')} />
          <ErrorAlert error={create.error} />
          <Button type="submit" loading={create.isPending}>Создать код</Button>
        </Stack>
      </form>
    </Modal>
  </Stack>;
}

// Only retain a submitted request while its outcome is unknown. A retry must reuse its ID.
function loadAttempt(key: string): CreateWithdrawalBody | undefined {
  try {
    const data = JSON.parse(sessionStorage.getItem(key) ?? 'null');
    if (data && typeof data.requestId === 'string' && typeof data.wallet === 'string'
      && Number.isSafeInteger(data.amount)) return data;
  } catch { /* Storage may be disabled. */ }
}

function Withdrawals({ accountId, overview }: { accountId: string; overview: ReferralOverview }) {
  const { availableAmount, minimumAmount } = overview;
  const key = 'crump.withdrawal.' + accountId;
  const [unresolved, setUnresolved] = useState(() => loadAttempt(key));
  const [dialog, setDialog] = useState<'list' | 'input' | 'confirm'>();
  const client = useQueryClient();
  const submit = useCreateWithdrawal();
  const pending = useGetPendingWithdrawals(pendingFilter, {
    query: {
      refetchOnMount: 'always', refetchOnWindowFocus: 'always',
      refetchInterval: query => query.state.data?.length ? 15000 : false,
    },
  });
  const items = pending.data ?? [];
  const previous = useRef<string | undefined>(undefined);
  const ids = pending.data?.map(item => item.id).join(',');
  useEffect(() => {
    if (ids === undefined) return;
    if (previous.current !== undefined && previous.current !== ids) {
      for (const queryKey of [getGetDashboardQueryKey(), getGetReferralsQueryKey(), getGetOperationsQueryKey()]) {
        void client.invalidateQueries({ queryKey });
      }
    }
    previous.current = ids;
  }, [client, ids]);

  const form = useForm({
    initialValues: { amount: '' as number | string, wallet: '' },
    validate: {
      amount: value => Number.isSafeInteger(value) && Number(value) >= minimumAmount && Number(value) <= availableAmount
        ? null : 'Укажите целую сумму от ' + money.format(minimumAmount) + ' до ' + money.format(availableAmount),
      wallet: value => /^T[1-9A-HJ-NP-Za-km-z]{33}$/.test(value.trim()) ? null : 'Проверьте адрес кошелька TRC20.',
    },
  });
  const [attempt, setAttempt] = useState<CreateWithdrawalBody | undefined>(unresolved);
  function review() {
    const amount = Number(form.values.amount);
    const wallet = form.values.wallet.trim();
    const data = attempt && attempt.amount === amount && attempt.wallet === wallet
      ? attempt : { amount, wallet, requestId: crypto.randomUUID() };
    setAttempt(data);
    submit.reset();
    setDialog('confirm');
  }
  function remember(data?: CreateWithdrawalBody) {
    setUnresolved(data);
    try {
      if (data) sessionStorage.setItem(key, JSON.stringify(data));
      else sessionStorage.removeItem(key);
    } catch { /* The in-memory key still protects retries in this tab. */ }
  }

  function send(data: CreateWithdrawalBody) {
    remember(data);
    submit.mutate({ data }, {
      onError: error => {
        if (error instanceof ApiError && (error.status === 400 || error.status === 409)) {
          remember();
          void client.invalidateQueries({ queryKey: getGetReferralsQueryKey() });
        }
      },
      onSuccess: result => {
        remember();
        void client.invalidateQueries({ queryKey: getGetPendingWithdrawalsQueryKey() });
        void client.invalidateQueries({ queryKey: getGetOperationsQueryKey() });
        void client.invalidateQueries({ queryKey: getGetDashboardQueryKey() });
        void client.invalidateQueries({ queryKey: getGetReferralsQueryKey() });
        form.reset();
        setAttempt(undefined);
        setDialog(undefined);
        const message = { IN_PROGRESS: 'Заявка на вывод принята', REJECTED: 'Заявка отклонена', DONE: 'Заявка выполнена' };
        notifications.show({ message: message[result.status], color: result.status === 'REJECTED' ? 'yellow' : 'teal' });
      },
    });
  }

  return <Paper bg="var(--crump-soft)" p="lg" radius="md">
    <Stack align="flex-start" gap="sm">
      <Text fw={700}>Доступно к выводу</Text>
      <Title order={3} size="h2">{money.format(availableAmount)}</Title>
      <Text size="sm" c="dimmed">От {money.format(minimumAmount)} на кошелёк USDT TRC20</Text>
      <Group gap="xs">
        {unresolved
          ? <Button onClick={() => setDialog('confirm')}>Повторить запрос</Button>
          : <Button disabled={availableAmount < minimumAmount} onClick={() => setDialog('input')}>Вывести</Button>}
        {items.length > 0 && <Button variant="light" onClick={() => setDialog('list')}>Мои заявки на вывод</Button>}
      </Group>
      {unresolved && !submit.isPending && <Alert color="yellow">Ответ на заявку не получен. Повторите запрос с тем же номером, чтобы уточнить статус.</Alert>}
      <ErrorAlert error={pending.error} />
    </Stack>
    <Modal opened={dialog === 'list'} title="Мои заявки на вывод" centered onClose={() => setDialog(undefined)}>
      <Stack>
        {items.length === 0 && <Text>Все заявки обработаны</Text>}
        {items.map(item => <div key={item.id}>
          <Group justify="space-between"><Text fw={700}>{money.format(item.amount)}</Text>
            <Text size="sm">В обработке</Text></Group>
          <Text size="sm">{date.format(new Date(item.createdAt))}</Text>
          <Text size="xs" c="dimmed" style={{ overflowWrap: 'anywhere' }}>№ {item.id}</Text>
        </div>)}
        <Link to="/dashboard/history">История операций</Link>
      </Stack>
    </Modal>
    <Modal opened={dialog === 'input' || dialog === 'confirm'} centered
      onClose={() => { if (!submit.isPending) setDialog(undefined); }}
      title={dialog === 'confirm' ? 'Проверьте заявку' : 'Вывод средств'}>
      {dialog === 'confirm' && attempt ? <Stack>
        <Text fw={700}>{money.format(attempt.amount)} · USDT TRC20</Text>
        {unresolved && !submit.isPending && <Text size="sm">Повторная отправка с тем же номером не спишет деньги дважды</Text>}
        <Text style={{ overflowWrap: 'anywhere' }}>{attempt.wallet}</Text>
        <ErrorAlert error={submit.error} />
        <Group>
          {!unresolved && <Button variant="subtle" onClick={() => setDialog('input')}>Изменить</Button>}
          <Button loading={submit.isPending} onClick={() => send(attempt)}>Подтвердить вывод</Button>
        </Group>
      </Stack> : <form onSubmit={form.onSubmit(review)}>
        <Stack>
          <NumberInput required allowDecimal={false} allowNegative={false} label="Сумма в рублях"
            description={'Доступно ' + money.format(availableAmount)} {...form.getInputProps('amount')} />
          <TextInput required label="Адрес кошелька USDT TRC20" {...form.getInputProps('wallet')} />
          <Button type="submit">Продолжить</Button>
        </Stack>
      </form>}
    </Modal>
  </Paper>;
}
