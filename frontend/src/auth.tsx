import { Alert, Button, Paper, PasswordInput, Stack, Text, TextInput, Title } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useQueryClient } from '@tanstack/react-query';
import { ArrowRight, Check, KeyRound, Mail, MailOpen, UserRound, type LucideIcon } from 'lucide-react';
import { type ReactNode, useEffect, useState } from 'react';
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router';
import {
  useConfirmEmail, useForgotPassword, useLogin, useRegister, useResendConfirmation, useResetPassword,
} from './api/generated/configShop';
import { clearRegistration, readDraft, rememberRegistration, resendCode, saveDraft } from './referral-storage';
import { ApiError, setSession, withSessionLock } from './api/http';

const validateEmail = (value: string) => /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value.trim())
  ? null : 'Введите корректный адрес почты.';

const validatePassword = (value: string) => value.length < 12 || new TextEncoder().encode(value).length > 72
  ? 'Введите пароль от 12 символов, до 72 байт.' : null;

export function AuthCard({ title, icon: Icon = UserRound, centered, children }: {
  title: string;
  icon?: LucideIcon;
  centered?: boolean;
  children: ReactNode;
}) {
  return <div className="auth-section">
    <Paper className={centered ? 'auth-card auth-card-centered' : 'auth-card'} radius="lg" component="section">
      <Stack gap="lg">
        <div className="auth-heading">
          <div className="auth-icon">
            <Icon className="tile-icon" size={centered ? 30 : 24} strokeWidth={1.75} aria-hidden="true" />
          </div>
          <Title order={1}>{title}</Title>
        </div>
        {children}
      </Stack>
    </Paper>
  </div>;
}

function CheckMailCard({ email, children }: { email: string; children: ReactNode }) {
  return <AuthCard centered title="Проверьте почту" icon={MailOpen}>
    <Stack gap="sm" role="status">
      <Text fw={700} c="dark" className="auth-email">{email}</Text>
      <Text>Перейдите по ссылке в письме «Подтверждение почты».</Text>
      <Text size="sm">Нет письма? Проверьте папку «Спам».</Text>
    </Stack>
    <Stack gap="xs">
      <Button component={Link} to="/login" state={{ email }} variant="outline">Войти после подтверждения</Button>
      {children}
    </Stack>
  </AuthCard>;
}

export function ErrorAlert({ error }: { error: unknown }) {
  if (!error) return null;
  return <Alert color="red" role="alert">
    {error instanceof Error ? error.message : 'Не удалось выполнить запрос.'}
  </Alert>;
}

function SendMailButton({ retryAt, loading, onClick }: {
  retryAt?: number;
  loading: boolean;
  onClick?: () => void;
}) {
  const [seconds, setSeconds] = useState(0);
  useEffect(() => {
    let timer: number;
    function update() {
      const remaining = retryAt ? Math.max(0, Math.ceil((retryAt - Date.now()) / 1000)) : 0;
      setSeconds(remaining);
      if (remaining > 0) timer = window.setTimeout(update, 1000);
    }
    update();
    return () => window.clearTimeout(timer);
  }, [retryAt]);

  return <Button type={onClick ? 'button' : 'submit'} onClick={onClick} loading={loading} disabled={seconds > 0}
    c={seconds ? 'gray.7' : undefined}>
    {seconds ? `Повторить через ${seconds} с` : onClick ? 'Отправить письмо повторно' : 'Отправить письмо'}
  </Button>;
}

export function AuthPage({ mode }: { mode: 'login' | 'register' }) {
  const [search] = useSearchParams();
  const { state } = useLocation();
  const isRegister = mode === 'register';
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const topUp = search.get('topUp');
  const next = search.get('next');
  const allowedNext = ['/link-telegram.html', '/dashboard/history', '/dashboard?view=admin', '/dashboard?view=support'];
  const nextPage = next && allowedNext.includes(next) ? next
    : { pathname: '/dashboard', search: topUp ? new URLSearchParams({ topUp }).toString() : '' };
  const login = useLogin();
  const register = useRegister();
  const resend = useResendConfirmation();
  const form = useForm({
    initialValues: {
      email: !isRegister && typeof state?.email === 'string' ? state.email : '',
      password: '',
      referralCode: isRegister ? search.get('ref')?.slice(0, 255) ?? readDraft() : '',
    },
    validate: {
      email: validateEmail,
      password: isRegister ? validatePassword : (value) => value ? null : 'Введите пароль.',
    },
  });
  const mutation = isRegister ? register : login;
  const submitted = register.variables?.data;
  const resendState = { email: submitted?.email ?? form.values.email.trim(), referralCode: submitted?.referralCode };
  if (resend.data || register.data) {
    return <CheckMailCard email={resendState.email}>
      <Button component={Link} to="/resend-confirmation" state={resendState} variant="subtle">
        Запросить новое письмо
      </Button>
    </CheckMailCard>;
  }

  const failure = register.error instanceof ApiError ? register.error : null;
  const deliveryFailed = failure?.code === 'confirmation_delivery_failed';
  if (submitted && (deliveryFailed || failure?.code === 'email_not_confirmed')) {
    const { email, referralCode } = submitted;
    return <AuthCard title={deliveryFailed ? 'Не удалось отправить письмо' : 'Подтвердите почту'} icon={Mail}>
      <Alert color={deliveryFailed ? 'yellow' : 'blue'} style={{ overflowWrap: 'anywhere' }}>
        {deliveryFailed ? <>Регистрация сохранена. Запросите новое письмо на <strong>{email}</strong>.</>
          : <>Регистрация с адресом <strong>{email}</strong> уже начата. Если это были вы, подтвердите почту по ссылке
            из письма. Для входа понадобится пароль, который вы указали в первый раз.</>}
      </Alert>
      <ErrorAlert error={resend.error} />
      <SendMailButton loading={resend.isPending} retryAt={(resend.error ?? failure)?.retryAt}
        onClick={() => resend.mutate({ data: { email, referralCode: referralCode || resendCode(email) } },
          { onSuccess: () => saveDraft('') })} />
      <Button variant="subtle" disabled={resend.isPending} onClick={() => {
        resend.reset();
        register.reset();
        form.setFieldValue('password', '');
      }}>Изменить email</Button>
      <Link to="/login">Перейти ко входу</Link>
    </AuthCard>;
  }

  return <AuthCard title={isRegister ? 'Создать аккаунт' : 'Вход в аккаунт'}>
    <form onSubmit={form.onSubmit(async ({ email, password, referralCode }) => {
      try {
        if (isRegister) {
          if (referralCode.trim()) rememberRegistration(email, referralCode.trim());
          await register.mutateAsync({ data: { email: email.trim(), password, referralCode: referralCode.trim() || undefined } });
          saveDraft('');
        } else {
          await withSessionLock(async () => {
            const { accessToken } = await login.mutateAsync({ data: { email: email.trim(), password } });
            queryClient.clear();
            setSession(accessToken);
          });
          navigate(nextPage, { replace: true });
        }
      } catch {
        // The mutation supplies the message shown below the fields.
      }
    })}>
      <Stack>
        <TextInput label="Почта" type="email" autoComplete="username" maxLength={320} required
          {...form.getInputProps('email')} />
        <PasswordInput label="Пароль" autoComplete={isRegister ? 'new-password' : 'current-password'}
          maxLength={72} minLength={isRegister ? 12 : undefined} required {...form.getInputProps('password')} />
        {isRegister && <TextInput label="Реферальный или рекламный код" maxLength={255}
          description="20 дней доступа с кодом, 5 дней без кода" value={form.values.referralCode}
          onChange={event => {
            form.setFieldValue('referralCode', event.currentTarget.value);
            saveDraft(event.currentTarget.value);
          }} />}
        <ErrorAlert error={mutation.error} />
        <Button type="submit" loading={mutation.isPending}>{isRegister ? 'Зарегистрироваться' : 'Войти'}</Button>
      </Stack>
    </form>
    {isRegister ? (
      <>
        <Text size="sm">Уже есть аккаунт? <Link to="/login">Войти</Link></Text>
        {register.isError && failure?.code !== 'email_already_registered' &&
          <Link to="/resend-confirmation" state={resendState}>Запросить письмо подтверждения</Link>}
      </>
    ) : (
      <div className="auth-links">
        <Link to="/forgot-password">Забыли пароль?</Link>
        <Link to="/resend-confirmation" state={resendState}>Запросить письмо подтверждения</Link>
        <Link to="/register">Создать аккаунт</Link>
      </div>
    )}
  </AuthCard>;
}

export function MailPage({ mode }: { mode: 'confirm' | 'password' }) {
  const { state } = useLocation();
  const resend = useResendConfirmation();
  const forgot = useForgotPassword();
  const action = mode === 'confirm' ? resend : forgot;
  const form = useForm({ initialValues: { email: typeof state?.email === 'string' ? state.email : '' },
    validate: { email: validateEmail } });

  if (resend.data) {
    return <CheckMailCard email={resend.variables.data.email}>
      <Button variant="subtle" onClick={() => resend.reset()}>Запросить новое письмо</Button>
    </CheckMailCard>;
  }

  return <AuthCard title={mode === 'confirm' ? 'Запросить новое письмо' : 'Восстановить пароль'} icon={Mail}>
    {forgot.data ? <Alert icon={<Mail size={18} />} color="teal">{forgot.data.message}</Alert> : (
      <form onSubmit={form.onSubmit(({ email }) => {
        if (mode === 'confirm') {
          const code = email.trim() === state?.email && typeof state?.referralCode === 'string'
            ? state.referralCode : resendCode(email);
          resend.mutate({ data: { email: email.trim(), referralCode: code } });
        }
        else forgot.mutate({ data: { email: email.trim() } });
      })}>
        <Stack>
          <TextInput label="Почта" type="email" autoComplete="username" maxLength={320} required
            {...form.getInputProps('email')} />
          <ErrorAlert error={action.error} />
          <SendMailButton loading={action.isPending}
            retryAt={resend.variables?.data.email === form.values.email.trim() ? resend.error?.retryAt : undefined} />
        </Stack>
      </form>
    )}
    {mode === 'confirm' ? <Button component={Link} to="/login" variant="outline">Вернуться ко входу</Button>
      : <Link to="/login">Вернуться ко входу</Link>}
  </AuthCard>;
}

function useEmailToken() {
  return useState(() => new URLSearchParams(window.location.hash.slice(1)).get('token') ?? '')[0];
}

function clearEmailToken() {
  window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
}

export function ConfirmPage() {
  const { hash } = useLocation();
  const params = new URLSearchParams(hash.slice(1));
  return <EmailConfirmation key={hash} token={params.get('token')} referralCode={params.get('ref') || undefined} />;
}

function EmailConfirmation({ token, referralCode }: { token: string | null; referralCode?: string }) {
  const confirm = useConfirmEmail({ mutation: { onSuccess: () => {
    clearRegistration(referralCode);
    clearEmailToken();
  } } });
  if (confirm.data) {
    const { trialCreated, promoMessage } = confirm.data;
    return <AuthCard centered title="Почта подтверждена" icon={Check}>
      <Stack gap="sm" role="status">
        <Text>{trialCreated
          ? 'Пробный доступ к VPN готов. Войдите в личный кабинет, чтобы подключиться.'
          : 'Пробный доступ пока недоступен. Войдите в личный кабинет, чтобы купить подписку.'}</Text>
        {promoMessage && <Text size="sm">{promoMessage}</Text>}
      </Stack>
      <Button component={Link} to="/login" rightSection={<ArrowRight size={18} />}>Продолжить</Button>
    </AuthCard>;
  }

  if (!token || confirm.error?.code === 'invalid_confirmation_token') {
    return <AuthCard centered title={token ? 'Ссылка недействительна' : 'Нужна ссылка из письма'} icon={Mail}>
      <Text>Откройте ссылку из последнего письма «Подтверждение почты» или запросите новое письмо.</Text>
      <Button component={Link} to="/resend-confirmation">Запросить новое письмо</Button>
    </AuthCard>;
  }

  return <AuthCard centered title="Остался один шаг" icon={Mail}>
    <Text>Подтвердите почту, чтобы завершить регистрацию в Crump.</Text>
    {referralCode && <Text style={{ overflowWrap: 'anywhere' }}>Промокод — {referralCode}</Text>}
    <ErrorAlert error={confirm.error} />
    <Button onClick={() => confirm.mutate({ data: { token, referralCode } })} loading={confirm.isPending}>
      Подтвердить почту
    </Button>
  </AuthCard>;
}

export function ResetPage() {
  const token = useEmailToken();
  const queryClient = useQueryClient();
  const reset = useResetPassword({
    mutation: { onSuccess: () => { clearEmailToken(); setSession(); queryClient.clear(); } },
  });
  const [done, setDone] = useState(false);
  const form = useForm({ initialValues: { password: '' }, validate: { password: validatePassword } });

  return <AuthCard title="Установить новый пароль" icon={KeyRound}>
    {done ? (
      <>
        <Alert color="teal">Пароль изменён.</Alert>
        <Button component={Link} to="/login">Войти с новым паролем</Button>
      </>
    ) : token ? (
      <form onSubmit={form.onSubmit(async ({ password }) => {
        try {
          await withSessionLock(() => reset.mutateAsync({ data: { token, password } }));
          setDone(true);
        } catch {
          // The mutation supplies the message shown below the field.
        }
      })}>
        <Stack>
          <PasswordInput label="Новый пароль" autoComplete="new-password" minLength={12} maxLength={72} required
            {...form.getInputProps('password')} />
          <ErrorAlert error={reset.error} />
          <Button type="submit" loading={reset.isPending}>Сохранить пароль</Button>
        </Stack>
      </form>
    ) : <Alert color="yellow">Откройте ссылку из письма или запросите новую.</Alert>}
    {!done && <Link to="/forgot-password">Запросить новую ссылку</Link>}
  </AuthCard>;
}
