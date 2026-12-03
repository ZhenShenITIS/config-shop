import { Alert, Button, Loader, Paper, Stack, Table, Text, Title } from '@mantine/core';
import { Link } from 'react-router';
import { useGetShopInfo } from './api/generated/configShop';

const rubles = new Intl.NumberFormat('ru-RU', { style: 'currency', currency: 'RUB', maximumFractionDigits: 0 });

export function InfoPage() {
  const info = useGetShopInfo();
  const data = info.data;
  const seller = data?.seller;
  const details = [
    ['ФИО', seller?.name],
    ['ИНН', seller?.inn],
    ['Телефон', seller?.phone],
    ['Электронная почта', seller?.email],
    ['Почтовый адрес', seller?.address],
  ].filter(([, value]) => value?.trim());

  return <Stack gap="xl">
    <Title order={1}>Об услуге Crump</Title>

    <Paper className="dashboard-card" withBorder component="section">
      <Stack>
        <Title order={2} size="h3">Подписка и цены</Title>
        <Text>Подписка на VPN-сервис Crump даёт доступ к подключению через приложение Happ. Стоимость продления
          зависит от выбранного срока и действующего лимита устройств.</Text>
        {info.isPending && <Loader size="sm" aria-label="Загружаем цены и сведения об исполнителе" />}
        {info.isError && <Alert color="red" title="Не удалось загрузить цены и сведения об исполнителе">
          <Button variant="subtle" onClick={() => void info.refetch()}>Повторить</Button>
        </Alert>}
        {data && <Table.ScrollContainer minWidth={500}>
          <Table striped>
            <Table.Thead>
              <Table.Tr>
                <Table.Th scope="col">Лимит устройств</Table.Th>
                {data.catalog.periods.map(days => <Table.Th scope="col" key={days}>{days} дней</Table.Th>)}
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {data.catalog.rows.map(({ devices, prices }) => <Table.Tr key={devices}>
                <Table.Th scope="row">{devices}</Table.Th>
                {prices.map((price, index) => <Table.Td key={data.catalog.periods[index]}>{rubles.format(price)}</Table.Td>)}
              </Table.Tr>)}
            </Table.Tbody>
          </Table>
        </Table.ScrollContainer>}
      </Stack>
    </Paper>

    <Paper className="dashboard-card" withBorder component="section">
      <Stack gap="sm">
        <Title order={2} size="h3">Как получить доступ</Title>
        <Text>После оплаты пополнения деньги зачисляются на баланс. В <Link to="/dashboard">личном кабинете</Link> выберите
          подписку, нажмите «Продлить», укажите срок и подтвердите списание с баланса.</Text>
        <Text>После продления новый срок действия отобразится в разделе «Подписки». Там же можно открыть ссылку
          для подключения в Happ.</Text>
      </Stack>
    </Paper>

    {data && <Paper className="dashboard-card" withBorder component="section">
      <Stack gap="sm">
        <Title order={2} size="h3">Сведения об исполнителе</Title>
        {details.length > 0 ? <>
          <Text>Самозанятое физическое лицо</Text>
          <dl className="seller-details">
            {details.map(([label, value]) => <div key={label}>
              <dt>{label}</dt>
              <dd>{value}</dd>
            </div>)}
          </dl>
        </> : <Text>Сведения об исполнителе пока не опубликованы.</Text>}
        {/^https?:\/\//i.test(data.agreementUrl) && <a href={data.agreementUrl}>Пользовательское соглашение</a>}
      </Stack>
    </Paper>}
  </Stack>;
}
