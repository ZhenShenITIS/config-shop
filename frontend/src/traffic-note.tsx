import { List } from '@mantine/core';

export function TrafficNote() {
  return <List size="sm" spacing={4} withPadding>
    <List.Item>Обычные подключения НЕ расходуют трафик обходов</List.Item>
    <List.Item>Для обычных подключений доступно 1&nbsp;ТБ трафика в месяц</List.Item>
    <List.Item>Расход больше 1&nbsp;ТБ в месяц на обычных подключениях будет использовать трафик обходов</List.Item>
  </List>;
}
