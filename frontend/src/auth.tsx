import { Alert, Button, Paper, PasswordInput, Stack, Text, TextInput, Title } from '@mantine/core';
import { useForm } from '@mantine/form';
import { useQueryClient } from '@tanstack/react-query';
import { KeyRound, Mail, UserRound, type LucideIcon } from 'lucide-react';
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

export function AuthCard({ title, icon: Icon = UserRound, children }: {
  title: string;
  icon?: LucideIcon;
  children: ReactNode;
}) {
  return <div className="auth-section">
    <Paper className="auth-card" radius="lg" component="section">
      <Stack gap="lg">
        <div className="auth-heading">
          <Icon className="tile-icon" size={24} strokeWidth={1.75} aria-hidden="true" />
          <Title order={1}>{title}</Title>
        </div>
        {children}
      </Stack>
    </Paper>
  </div>;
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
    initialValues: { email: '', password: '', referralCode: isRegister ? search.get('ref')?.slice(0, 255) ?? readDraft() : '' },
    validate: {
      email: validateEmail,
      password: isRegister ? validatePassword : (value) => value ? null : 'Введите пароль.',
    },
  });
  const mutation = isRegister ? register : login;
  const submitted = register.variables?.data;
  const resendState = { email: submitted?.email ?? form.values.email.trim(), referralCode: submitted?.referralCode };
  const success = resend.data ?? register.data;

  if (success) {
    return <AuthCard title="Проверьте почту" icon={Mail}>
      <Alert icon={<Mail size={18} />} color="teal">{success.message}</Alert>
      <Link to="/resend-confirmation" state={resendState}>Отправить письмо повторно</Link>
      <Link to="/login">Перейти ко входу</Link>
    </AuthCard>;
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
        {isRegister && <TextInput label="Реферальный код" maxLength={255}
          description="20 дней доступа с кодом, 5 дней без кода." value={form.values.referralCode}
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

  return <AuthCard title={mode === 'confirm' ? 'Письмо подтверждения' : 'Восстановить пароль'} icon={Mail}>
    {action.data ? <Alert icon={<Mail size={18} />} color="teal">{action.data.message}</Alert> : (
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
    <Link to="/login">Вернуться ко входу</Link>
  </AuthCard>;
}

function useEmailToken() {
  return useState(() => new URLSearchParams(window.location.hash.slice(1)).get('token') ?? '')[0];
}

function clearEmailToken() {
  window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
}

export function ConfirmPage() {
  const token = useEmailToken();
  const [referralCode] = useState(() => new URLSearchParams(window.location.hash.slice(1)).get('ref') || undefined);
  const confirm = useConfirmEmail({ mutation: { onSuccess: () => {
    clearRegistration(referralCode);
    clearEmailToken();
  } } });
  return <AuthCard title="Подтвердить почту" icon={Mail}>
    {confirm.data ? (
      <>
        <Alert color={confirm.data.trialCreated ? 'teal' : 'yellow'}>{confirm.data.message}</Alert>
        {confirm.data.promoMessage && <Alert>{confirm.data.promoMessage}</Alert>}
        <Button component={Link} to="/login">Перейти ко входу</Button>
      </>
    ) : (
      <>
        <ErrorAlert error={confirm.error} />
        {referralCode && <Text style={{ overflowWrap: 'anywhere' }}>Реферальный код — {referralCode}</Text>}
        {token ? <Button onClick={() => confirm.mutate({ data: { token, referralCode } })} loading={confirm.isPending}>Подтвердить</Button>
          : <Alert color="yellow">Откройте ссылку из письма или запросите новую.</Alert>}
        <Link to="/resend-confirmation">Запросить новое письмо</Link>
      </>
    )}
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
