import { Alert, Button, Group, Stack, TextInput } from '@mantine/core';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import {
  getGetDashboardQueryKey, getGetRenewalOptionsQueryKey, getGetSubscriptionQueryKey,
  useActivatePromoCode, useGetPromoActivation,
} from './api/generated/configShop';
import { ErrorAlert } from './auth';

export function PromoCodeAction({ subscriptionId }: { subscriptionId?: string }) {
  const [code, setCode] = useState('');
  const client = useQueryClient();
  const activation = useActivatePromoCode({
    mutation: {
      onSuccess: result => {
        if (result.reward === 'BALANCE') void client.invalidateQueries({ queryKey: getGetDashboardQueryKey() });
      },
    },
  });
  const operationId = activation.data?.operationId ?? '';
  const status = useGetPromoActivation(operationId, {
    query: {
      enabled: Boolean(operationId) && activation.data?.status === 'PENDING',
      refetchInterval: query => query.state.data?.status === 'APPLIED' || query.state.data?.status === 'MANUAL_REVIEW'
        ? false : 3000,
    },
  });
  const result = status.data ?? activation.data;
  const extendedSubscription = result?.status === 'APPLIED' ? result.subscriptionId : undefined;

  useEffect(() => {
    if (!extendedSubscription) return;
    void client.invalidateQueries({ queryKey: getGetSubscriptionQueryKey(extendedSubscription) });
    void client.invalidateQueries({ queryKey: getGetRenewalOptionsQueryKey(extendedSubscription) });
  }, [client, extendedSubscription]);

  const label = result?.referral ? 'Реферальный промокод' : 'Промокод';
  const processing = result?.status === 'PENDING';

  return <form onSubmit={event => {
    event.preventDefault();
    if (code.trim() && !processing && !activation.isPending) {
      activation.mutate({ data: { code: code.trim(), subscriptionId } });
    }
  }}>
    <Stack gap="sm">
      <Group align="flex-end">
        <TextInput label="Промокод" description={subscriptionId ? 'Дни доступа начисляются на выбранную подписку.' : undefined}
          value={code} onChange={event => {
            activation.reset();
            setCode(event.currentTarget.value);
          }} maxLength={255} disabled={activation.isPending || processing} />
        <Button type="submit" variant="light" loading={activation.isPending} disabled={!code.trim() || processing}>
          Активировать
        </Button>
      </Group>
      <ErrorAlert error={activation.error ?? status.error} />
      {processing && <Alert color="blue">{label} принят. Срок подписки обновится после обработки.</Alert>}
      {result?.status === 'APPLIED' && <Alert color="teal">
        {result.reward === 'BALANCE' ? 'Промокод применён. Баланс пополнен.'
          : label + ' применён. Добавлено дней доступа — ' + result.days + '.'}
      </Alert>}
      {result?.status === 'MANUAL_REVIEW' && <Alert color="yellow">Продление требует проверки. Обратитесь в поддержку.</Alert>}
    </Stack>
  </form>;
}
