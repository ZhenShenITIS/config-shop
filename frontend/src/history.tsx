import { Button, Group, Loader, Paper, Stack, Text, Title } from '@mantine/core';
import { ArrowLeft } from 'lucide-react';
import { useState } from 'react';
import { Link } from 'react-router';
import { useGetOperations, type OperationHistoryItem } from './api/generated/configShop';
import { ErrorAlert } from './auth';

const labels: Record<OperationHistoryItem['type'], string> = {
  SUBSCRIPTION_PURCHASE: 'Покупка доступа',
  TRAFFIC_PURCHASE: 'Покупка трафика обходов',
  DEVICE_PURCHASE: 'Покупка устройств',
  TOP_UP_EXTERNAL: 'Пополнение баланса',
  ADMIN: 'Корректировка баланса',
  TOP_UP_REFERRAL: 'Реферальное начисление',
  TOP_UP_PROMO_CODE: 'Начисление по промокоду',
  WITHDRAWAL: 'Заявка на вывод',
  WITHDRAWAL_REJECT: 'Возврат отклонённого вывода',
};

const withdrawalLabels = {
  REJECTED: 'Отклонена',
  DONE: 'Выполнена',
  IN_PROGRESS: 'В обработке',
};
const money = new Intl.NumberFormat('ru-RU', {
  style: 'currency', currency: 'RUB', maximumFractionDigits: 0, signDisplay: 'exceptZero',
});
const date = new Intl.DateTimeFormat('ru-RU', { dateStyle: 'medium', timeStyle: 'short' });
const days = new Intl.NumberFormat('ru-RU', { style: 'unit', unit: 'day', unitDisplay: 'long' });

function detail(operation: OperationHistoryItem) {
  switch (operation.type) {
    case 'SUBSCRIPTION_PURCHASE': return operation.durationDays && days.format(operation.durationDays);
    case 'TRAFFIC_PURCHASE': return operation.trafficGb && operation.trafficGb + ' ГБ';
    case 'DEVICE_PURCHASE': return operation.deviceCount && operation.deviceCount + ' шт.';
    case 'WITHDRAWAL': return operation.withdrawalStatus && withdrawalLabels[operation.withdrawalStatus];
  }
}

export function OperationRows({ items }: { items: OperationHistoryItem[] }) {
  return <ul className="history-list" role="list">
    {items.map(operation => {
      const description = detail(operation);
      return <li key={operation.id} className="history-row">
        <div>
          <Text fw={700}>{labels[operation.type]}</Text>
          <Text size="sm" c="dimmed">
            <time dateTime={operation.createdAt}>{date.format(new Date(operation.createdAt))}</time>
            {description && <> · {description}</>}
          </Text>
          {operation.withdrawalId && <Text size="xs" c="dimmed" style={{ overflowWrap: 'anywhere' }}>
            № {operation.withdrawalId}
          </Text>}
        </div>
        <Text fw={700} className="history-amount" c={operation.amount > 0 ? 'teal.9' : undefined}>
          {money.format(operation.amount)}
        </Text>
      </li>;
    })}
  </ul>;
}

export function HistoryPage() {
  const [page, setPage] = useState(0);
  const history = useGetOperations({ page }, { query: { staleTime: 0 } });
  const result = history.data;

  return <section className="dashboard-section">
    <Stack className="site-inner page-section" gap="lg">
      <Button component={Link} to="/dashboard" variant="subtle" leftSection={<ArrowLeft size={17} />} w="fit-content">
        В кабинет
      </Button>
      <Title order={1} className="page-title">История <span>операций</span></Title>
      <Paper className="dashboard-card" withBorder radius="lg">
        <Stack gap="md">
          {history.isPending ? <Loader size="sm" aria-label="Загружаем историю операций" />
            : history.isError ? <Stack align="flex-start">
              <ErrorAlert error={history.error} />
              <Button variant="light" onClick={() => void history.refetch()} loading={history.isFetching}>Повторить</Button>
            </Stack>
            : result?.items.length ? <OperationRows items={result.items} />
            : <Text c="dimmed">{page === 0 ? 'У вас пока нет операций' : 'На этой странице нет операций'}</Text>}
          {(page > 0 || (result?.totalPages ?? 0) > 1) &&
            <Group component="nav" aria-label="Страницы истории" justify="space-between" gap="xs">
              <Button variant="light" size="sm" disabled={page === 0} onClick={() => setPage(page - 1)}>Назад</Button>
              <Text size="sm" c="dimmed" role="status">
                Страница {page + 1}{result && result.totalPages > page && ' из ' + result.totalPages}
              </Text>
              <Button variant="light" size="sm" disabled={!result || page + 1 >= result.totalPages}
                onClick={() => setPage(page + 1)}>Дальше</Button>
            </Group>}
        </Stack>
      </Paper>
    </Stack>
  </section>;
}
