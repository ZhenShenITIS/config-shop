import {
  ActionIcon, Badge, Button, Checkbox, FileButton, Flex, Group, Loader, Modal, Paper,
  Stack, Text, Textarea, TextInput, Title, UnstyledButton,
} from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, ChevronLeft, ChevronRight, Image, MessageCircle, Paperclip, Search, Send, X } from 'lucide-react';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Link } from 'react-router';
import {
  getAdminSupportMessages, getAdminSupportPhoto, getSupportMessages, getSupportPhoto,
  getGetAdminSupportChatsQueryKey, sendAdminSupportMessage, sendSupportMessage, useGetAdminSupportChats,
  type SupportChat, type SupportMessageInput,
} from './api/generated/configShop';
import { ErrorAlert } from './auth';

const date = new Intl.DateTimeFormat('ru-RU', { dateStyle: 'short', timeStyle: 'short' });
const refreshInterval = 5_000;

export type ChatSelection = Pick<SupportChat, 'accountId' | 'email'>;

export function CustomerSupportPage() {
  return <section className="dashboard-section">
    <Stack className="site-inner page-section" gap="lg">
      <Button component={Link} to="/dashboard" variant="subtle" w="fit-content" leftSection={<ArrowLeft size={17} />}>
        В личный кабинет
      </Button>
      <Title order={1} className="page-title">Поддержка</Title>
      <ChatThread />
    </Stack>
  </section>;
}

export function AdminSupportChats({ selected, onSelect, onOpenAccount }: {
  selected?: ChatSelection;
  onSelect: (chat?: ChatSelection) => void;
  onOpenAccount: (id: string) => void;
}) {
  const [search, setSearch] = useState('');
  const [awaitingReply, setAwaitingReply] = useState(false);
  const [page, setPage] = useState(0);
  const [debouncedSearch] = useDebouncedValue(search.trim(), 250);
  const chats = useGetAdminSupportChats({ search: debouncedSearch, awaitingReply, page },
    { query: { refetchInterval: refreshInterval } });

  return <div className="support-admin-grid" data-open={selected ? 'true' : undefined}>
    <Paper className="support-sidebar" withBorder>
      <Stack gap="sm" p="md">
        <TextInput aria-label="Поиск по email или ID аккаунта" placeholder="Email или ID аккаунта"
          leftSection={<Search size={17} />} maxLength={320} value={search}
          onChange={event => { setSearch(event.currentTarget.value); setPage(0); }} />
        <Checkbox label="Ждут ответа" checked={awaitingReply}
          onChange={event => { setAwaitingReply(event.currentTarget.checked); setPage(0); }} />
      </Stack>
      <div className="support-chat-list" aria-label="Список чатов">
        {chats.isPending && <Loader m="md" size="sm" aria-label="Загружаем чаты" />}
        {chats.isError && <Stack p="md" gap="xs">
          <ErrorAlert error={chats.error} />
          <Button variant="light" onClick={() => void chats.refetch()}>Повторить</Button>
        </Stack>}
        {!chats.isPending && !chats.isError && !chats.data?.items.length
          && <Text p="md" c="dimmed" size="sm">Диалоги не найдены.</Text>}
        {chats.data?.items.map(chat => <UnstyledButton key={chat.accountId} className="support-chat-row"
          aria-current={selected?.accountId === chat.accountId ? 'true' : undefined} onClick={() => onSelect(chat)}>
          <Text truncate fw={700} title={chat.email}>{chat.email}</Text>
          <Text truncate size="sm" c="dimmed">
            {chat.awaitingReply ? '' : 'Поддержка · '}{chat.preview ?? (chat.hasPhoto ? 'Фото' : '')}
          </Text>
          <Group gap={6} justify="space-between" mt={4}>
            <Text component="time" dateTime={chat.updatedAt} size="xs" c="dimmed">{date.format(new Date(chat.updatedAt))}</Text>
            {chat.awaitingReply && <Badge color="orange" variant="light" size="xs">Ждёт ответа</Badge>}
          </Group>
        </UnstyledButton>)}
      </div>
      {(page > 0 || chats.data?.hasNext) && <Group justify="space-between" p="sm">
        <ActionIcon variant="subtle" aria-label="Предыдущая страница чатов" disabled={page === 0 || chats.isFetching}
          onClick={() => setPage(current => current - 1)}><ChevronLeft size={18} /></ActionIcon>
        <Text size="sm" c="dimmed">{page + 1}</Text>
        <ActionIcon variant="subtle" aria-label="Следующая страница чатов" disabled={!chats.data?.hasNext || chats.isFetching}
          onClick={() => setPage(current => current + 1)}><ChevronRight size={18} /></ActionIcon>
      </Group>}
    </Paper>
    {selected
      ? <ChatThread key={selected.accountId} account={selected}
          onBack={() => onSelect(undefined)} onOpenAccount={() => onOpenAccount(selected.accountId)} />
      : <Paper className="support-empty-thread" withBorder>
          <MessageCircle size={26} aria-hidden="true" />
          <Text size="sm">Выберите чат</Text>
        </Paper>}
  </div>;
}

function ChatThread({ account, onBack, onOpenAccount }: {
  account?: ChatSelection;
  onBack?: () => void;
  onOpenAccount?: () => void;
}) {
  const client = useQueryClient();
  const historyKey = ['support-chat', account?.accountId ?? 'customer'];
  const history = useInfiniteQuery({
    queryKey: historyKey,
    queryFn: ({ pageParam, signal }) => account
      ? getAdminSupportMessages(account.accountId, { before: pageParam }, { signal })
      : getSupportMessages({ before: pageParam }, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: last => last.nextBefore ?? undefined,
    refetchInterval: refreshInterval,
  });
  const items = history.data ? [...history.data.pages].reverse().flatMap(page => page.items) : [];
  const lastId = items.at(-1)?.id;
  const firstId = items.at(0)?.id;
  const viewport = useRef<HTMLDivElement>(null);
  const follow = useRef(true);
  const olderScroll = useRef<{ firstId?: string; height: number; top: number }>(undefined);
  const [text, setText] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [fileError, setFileError] = useState('');
  const [openedPhoto, setOpenedPhoto] = useState<string>();
  const resetFile = useRef<() => void>(null);
  const pendingRequest = useRef<string>(undefined);
  const send = useMutation({
    mutationFn: (data: SupportMessageInput) =>
      account ? sendAdminSupportMessage(account.accountId, data) : sendSupportMessage(data),
    onSuccess: async () => {
      follow.current = true;
      setText('');
      setFile(null);
      resetFile.current?.();
      pendingRequest.current = undefined;
      await Promise.all([
        client.invalidateQueries({ queryKey: historyKey }),
        account && client.invalidateQueries({ queryKey: getGetAdminSupportChatsQueryKey() }),
      ]);
    },
  });

  useLayoutEffect(() => {
    const scroll = viewport.current;
    if (!scroll) return;
    const previous = olderScroll.current;
    if (previous && previous.firstId !== firstId) {
      scroll.scrollTop = previous.top + scroll.scrollHeight - previous.height;
      olderScroll.current = undefined;
    } else if (follow.current) {
      scroll.scrollTop = scroll.scrollHeight;
    }
  }, [firstId, lastId]);

  async function loadOlder() {
    const scroll = viewport.current;
    if (scroll) olderScroll.current = { firstId, height: scroll.scrollHeight, top: scroll.scrollTop };
    const result = await history.fetchNextPage();
    if (result.isFetchNextPageError) olderScroll.current = undefined;
  }

  function chooseFile(next: File | null) {
    pendingRequest.current = undefined;
    send.reset();
    if (next && (next.size === 0 || next.size > 5 * 1024 * 1024 || !['image/jpeg', 'image/png'].includes(next.type))) {
      setFile(null);
      setFileError('Выберите фото JPEG или PNG до 5 МБ.');
      resetFile.current?.();
      return;
    }
    setFileError('');
    setFile(next);
    if (!next) resetFile.current?.();
  }

  return <Paper className="support-thread" withBorder>
    {account && <Group p="md" className="support-thread-header" justify="space-between" gap="xs">
      <Group gap="xs" wrap="nowrap" className="support-thread-name">
        <ActionIcon className="support-back" variant="subtle" aria-label="К списку чатов" onClick={onBack}>
          <ArrowLeft size={20} />
        </ActionIcon>
        <Title order={2} size="h5" className="admin-identifier">{account.email}</Title>
      </Group>
      <Button variant="subtle" size="compact-sm" onClick={onOpenAccount}>Карточка аккаунта</Button>
    </Group>}
    <div className="support-viewport" aria-label="История переписки" tabIndex={0} ref={viewport}
      onScroll={event => {
        const scroll = event.currentTarget;
        follow.current = scroll.scrollHeight - scroll.clientHeight - scroll.scrollTop < 64;
      }}>
      <Stack gap="sm">
        {history.isPending && <Loader size="sm" aria-label="Загружаем переписку" />}
        {history.isError && <Stack align="flex-start" gap="xs">
          <ErrorAlert error={history.error} />
          {!history.isFetchNextPageError && <Button variant="light" onClick={() => void history.refetch()}>Повторить</Button>}
        </Stack>}
        {history.hasNextPage && <Button variant="subtle" size="xs" mx="auto" loading={history.isFetchingNextPage}
          onClick={() => void loadOlder()}>Ранние сообщения</Button>}
        {history.isSuccess && items.length === 0
          && <Text c="dimmed" size="sm">{account ? 'Переписка пока пуста.' : 'Опишите, чем вам помочь.'}</Text>}
        <ol className="support-messages">
          {items.map(message => {
            const own = message.sender === (account ? 'SUPPORT' : 'CUSTOMER');
            return <li key={message.id} className="support-bubble" data-own={own ? 'true' : undefined}>
              <Group gap="xs" mb={4}>
                <Text fw={700} size="xs">{own ? 'Вы' : account ? 'Клиент' : 'Поддержка'}</Text>
                <Text component="time" dateTime={message.createdAt} c="dimmed" size="xs">{date.format(new Date(message.createdAt))}</Text>
              </Group>
              {message.text && <Text size="sm" className="support-message-text">{message.text}</Text>}
              {message.hasPhoto && <Button size="compact-sm" variant="light" mt={message.text ? 6 : 0}
                leftSection={<Image size={16} />} onClick={() => setOpenedPhoto(message.id)}>Открыть фото</Button>}
            </li>;
          })}
        </ol>
      </Stack>
    </div>
    <form className="support-composer" onSubmit={event => {
      event.preventDefault();
      if ((!text.trim() && !file) || send.isPending) return;
      pendingRequest.current ??= crypto.randomUUID();
      send.mutate({ requestId: pendingRequest.current, text: text.trim() || undefined, photo: file ?? undefined });
    }}>
      <Stack gap="xs">
        <ErrorAlert error={send.error} />
        <Textarea label="Сообщение" placeholder="Напишите сообщение" maxLength={4000} autosize minRows={2} maxRows={6}
          value={text} disabled={send.isPending || !history.data} onChange={event => {
            pendingRequest.current = undefined;
            send.reset();
            setText(event.currentTarget.value);
          }} />
        {fileError && <Text c="red" size="sm" role="alert">{fileError}</Text>}
        <Flex gap="xs" align="center" justify="space-between" wrap="wrap">
          {file ? <Group gap={4} wrap="nowrap" className="support-file">
            <Text size="sm" truncate>{file.name}</Text>
            <ActionIcon variant="subtle" aria-label="Убрать фото" disabled={send.isPending} onClick={() => chooseFile(null)}>
              <X size={17} />
            </ActionIcon>
          </Group> : <FileButton accept="image/jpeg,image/png" resetRef={resetFile} onChange={chooseFile}>
            {props => <Button {...props} type="button" size="sm" variant="subtle" disabled={send.isPending || !history.data}
              leftSection={<Paperclip size={17} />}>Прикрепить фото</Button>}
          </FileButton>}
          <Button type="submit" size="sm" leftSection={<Send size={16} />} loading={send.isPending}
            disabled={!history.data || (!text.trim() && !file)}>Отправить</Button>
        </Flex>
      </Stack>
    </form>
    {openedPhoto && <PhotoModal accountId={account?.accountId} messageId={openedPhoto} onClose={() => setOpenedPhoto(undefined)} />}
  </Paper>;
}

function PhotoModal({ accountId, messageId, onClose }: { accountId?: string; messageId: string; onClose: () => void }) {
  const [url, setUrl] = useState<string>();
  const photo = useQuery({
    queryKey: ['support-photo', accountId ?? 'customer', messageId],
    queryFn: ({ signal }) => accountId ? getAdminSupportPhoto(accountId, messageId, { signal, responseType: 'blob' })
      : getSupportPhoto(messageId, { signal, responseType: 'blob' }),
    gcTime: 0,
    staleTime: Infinity,
  });

  useEffect(() => {
    if (!photo.data) return;
    const objectUrl = URL.createObjectURL(photo.data);
    setUrl(objectUrl);
    return () => URL.revokeObjectURL(objectUrl);
  }, [photo.data]);

  return <Modal opened onClose={onClose} title="Фото из переписки" size="xl" centered>
    {photo.isPending && <Loader size="sm" aria-label="Загружаем фото" />}
    {photo.isError && <Stack align="flex-start" gap="xs">
      <ErrorAlert error={photo.error} />
      <Button variant="light" onClick={() => void photo.refetch()}>Повторить</Button>
    </Stack>}
    {url && <img className="support-photo" src={url} alt="Фото из сообщения" />}
  </Modal>;
}
