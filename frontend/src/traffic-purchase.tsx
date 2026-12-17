import { Alert, Button, Group, Loader, Modal, Radio, Stack, Text } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useRef, useState } from 'react';
import { Link } from 'react-router';
import {
  getGetDashboardQueryKey, getGetSubscriptionQueryKey, useGetTrafficPackages, usePurchaseTraffic,
  type TrafficPurchase, type TrafficPurchaseRequest,
} from './api/generated/configShop';
import { ApiError } from './api/http';
import { ErrorAlert } from './auth';
import { TrafficNote } from './traffic-note';

const money = new Intl.NumberFormat('ru-RU', {
  style: 'currency', currency: 'RUB', maximumFractionDigits: 0,
});

function loadAttempt(key: string): TrafficPurchaseRequest | undefined {
  try {
    return JSON.parse(sessionStorage.getItem(key) ?? 'null') ?? undefined;
  } catch {
    return undefined;
  }
}

export function TrafficPurchaseAction({ accountId, id, balance, canStart = true }: {
  accountId: string;
  id: string;
  balance: number;
  canStart?: boolean;
}) {
  const storageKey = 'config-shop:traffic-purchase:' + accountId + ':' + id;
  const [opened, setOpened] = useState(false);
  const [attempt, setAttempt] = useState(() => loadAttempt(storageKey));
  const [selectedSize, setSelectedSize] = useState(String(attempt?.trafficGb ?? ''));
  const [result, setResult] = useState<TrafficPurchase>();
  const [storageFailed, setStorageFailed] = useState(false);
  const inFlight = useRef(false);
  const client = useQueryClient();
  const packages = useGetTrafficPackages({ query: { enabled: opened && !attempt && !result } });
  const purchase = usePurchaseTraffic();
  const selected = packages.data?.find(pack => String(pack.trafficGb) === selectedSize);

  function clearAttempt() {
    sessionStorage.removeItem(storageKey);
    setAttempt(undefined);
  }

  async function submit(request: TrafficPurchaseRequest) {
    if (inFlight.current) return;
    try {
      sessionStorage.setItem(storageKey, JSON.stringify(request));
    } catch {
      setStorageFailed(true);
      return;
    }

    inFlight.current = true;
    setStorageFailed(false);
    setAttempt(request);
    try {
      const next = await purchase.mutateAsync({ id, data: request });
      setResult(next);
      void client.invalidateQueries({ queryKey: getGetDashboardQueryKey() });
      void client.invalidateQueries({ queryKey: getGetSubscriptionQueryKey(id) });
      if (next.status === 'COMPLETED') clearAttempt();
    } catch (error) {
      if (error instanceof ApiError && [400, 402, 404, 409].includes(error.status)) {
        clearAttempt();
        setResult(undefined);
        if (error.status === 402) void client.invalidateQueries({ queryKey: getGetDashboardQueryKey() });
        if (error.status === 409) void packages.refetch();
      }
    } finally {
      inFlight.current = false;
    }
  }

  function close() {
    if (inFlight.current) return;
    setOpened(false);
    purchase.reset();
    if (result?.status === 'COMPLETED') {
      setResult(undefined);
      setSelectedSize('');
    }
  }

  if (!canStart && !attempt && !opened) return null;

  return <>
    <Button variant="light" onClick={() => setOpened(true)}>
      {attempt ? 'Проверить покупку трафика' : 'Купить трафик'}
    </Button>
    <Modal opened={opened} onClose={close} title="Покупка трафика" centered
      closeOnEscape={!purchase.isPending} closeOnClickOutside={!purchase.isPending}>
      <Stack>
        {storageFailed && <Alert color="red" role="alert">Браузер не смог сохранить данные покупки.</Alert>}
        {purchase.error instanceof ApiError && purchase.error.code === 'insufficient_balance'
          ? <Alert color="yellow" role="alert">{purchase.error.message}</Alert>
          : <ErrorAlert error={purchase.error} />}
        {result?.status === 'COMPLETED' ? <>
          <Alert color="teal" role="status">Начислено {result.trafficGb} ГБ. С баланса списано {money.format(result.price)}.</Alert>
          <Button onClick={close}>Готово</Button>
        </> : result?.status === 'MANUAL_REVIEW' ? <>
          <Alert color="yellow" role="status">
            Списано {money.format(result.price)}. Начисление {result.trafficGb} ГБ требует проверки.
            <Text size="sm" mt="xs" style={{ overflowWrap: 'anywhere' }}>Номер покупки {result.id}</Text>
          </Alert>
          <Button component={Link} to="/dashboard?view=support" variant="light">Связаться с поддержкой</Button>
          <Button variant="subtle" onClick={() => {
            clearAttempt();
            setResult(undefined);
            close();
          }}>Закрыть покупку</Button>
        </> : attempt ? <>
          {result?.status === 'APPLYING' && <Alert color="blue" role="status">Покупка оплачена. Проверяем начисление трафика.</Alert>}
          <Text>{attempt.trafficGb} ГБ · {money.format(attempt.price)}</Text>
          <Button loading={purchase.isPending} onClick={() => void submit(attempt)}>
            {result ? 'Проверить начисление' : 'Продолжить покупку'}
          </Button>
        </> : packages.isPending ? <Loader size="sm" aria-label="Загружаем пакеты трафика" />
          : !packages.data ? <>
            <ErrorAlert error={packages.error} />
            <Button variant="light" loading={packages.isFetching} onClick={() => void packages.refetch()}>Повторить</Button>
          </> : <form onSubmit={event => {
            event.preventDefault();
            if (selected && selected.price <= balance) {
              void submit({ id: crypto.randomUUID(), trafficGb: selected.trafficGb, price: selected.price });
            }
          }}>
            <Stack>
              <Radio.Group label="Пакет платного трафика*" value={selectedSize} onChange={setSelectedSize}>
                <Stack mt="xs" gap="sm">
                  {packages.data.map(pack => <Radio key={pack.trafficGb} value={String(pack.trafficGb)}
                    label={pack.trafficGb + ' ГБ · ' + money.format(pack.price)} />)}
                </Stack>
              </Radio.Group>
              <TrafficNote />
              <Group justify="space-between">
                <Text size="sm" c="dimmed">Баланс</Text>
                <Text fw={600}>{money.format(balance)}</Text>
              </Group>
              {selected && selected.price > balance && <Alert color="yellow">
                Пополните баланс на {money.format(selected.price - balance)}, чтобы купить этот пакет.
              </Alert>}
              <Button type="submit" disabled={!selected || selected.price > balance}>
                {selected ? 'Купить за ' + money.format(selected.price) : 'Купить'}
              </Button>
            </Stack>
          </form>}
      </Stack>
    </Modal>
  </>;
}
