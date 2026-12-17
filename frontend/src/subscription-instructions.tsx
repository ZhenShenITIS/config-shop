import { Button } from '@mantine/core';
import { ExternalLink } from 'lucide-react';
import { useGetSubscription } from './api/generated/configShop';

export function useSubscriptionConnection(id?: string) {
  const subscription = useGetSubscription(id ?? '', {
    query: { enabled: Boolean(id), refetchOnMount: 'always' },
  });
  const awaitingFirstActivation = subscription.data && Date.parse(subscription.data.expiresAt) === 0;
  return { subscription, awaitingFirstActivation };
}

export function InstructionButton({ url, children }: { url: string; children: string }) {
  return <Button component="a" href={url} target="_blank" rel="noopener noreferrer" leftSection={<ExternalLink size={16} />}>
    {children}
  </Button>;
}
