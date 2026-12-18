import { ActionIcon, Button, Group, Menu } from '@mantine/core';
import {
  AppWindow, ArrowDown, ArrowRight, ArrowUpRight, Gift, Menu as MenuIcon, MessageCirclePlus,
  MonitorSmartphone, Signal, UsersRound,
} from 'lucide-react';
import { useEffect } from 'react';
import { Link, NavLink, Outlet, useLocation } from 'react-router';
import { saveDraft } from './referral-storage';
import { useGetDashboard, useGetMe } from './api/generated/configShop';
import { restoreSession, useSession } from './api/http';
import logoUrl from './assets/logo-snowflake.svg?no-inline';
import { DeviceIllustration } from './device-illustration';
import { InstructionButton, useSubscriptionConnection } from './subscription-instructions';
import { TrafficNote } from './traffic-note';

const sections = [
  { hash: '#features', label: 'Преимущества' },
  { hash: '#referrals', label: 'Реферальная программа' },
  { hash: '#start', label: 'Как подключиться' },
];

const features = [
  {
    icon: MonitorSmartphone,
    title: 'Без лимита устройств',
    description: 'Добавляйте сколько угодно устройств по одной ссылке. За новый телефон или ноутбук доплачивать не нужно',
  },
  {
    icon: AppWindow,
    title: 'Без привязки к Happ',
    description: 'Выбирайте VPN-клиент с поддержкой подписок. Чтобы сменить приложение, просто добавьте в него ту же ссылку',
  },
  {
    icon: Signal,
    title: 'Без ограничений мобильных сетей',
    description: 'При ограничениях мобильной связи используйте наши специальные подключения',
  },
  {
    icon: MessageCirclePlus,
    title: 'Функции по запросу',
    description: 'Расскажите, чего вам не хватает. Обсудим, как доработать Crump под вашу задачу',
    link: '/dashboard?view=support',
  },
];

function Wordmark() {
  return <Link className="wordmark" to="/" aria-label="Crump — главная">
    <img className="brand-logo" src={logoUrl} alt="" width={36} height={36} />
    Crump
  </Link>;
}

export function Layout() {
  const signedIn = useSession() === 'authenticated';
  const { pathname, hash, search, key } = useLocation();
  const anchorNavigationKey = hash ? key : null;
  const profile = useGetMe({ query: { enabled: signedIn } });
  const admin = signedIn && profile.isSuccess && profile.data.admin;
  const view = pathname === '/dashboard' ? new URLSearchParams(search).get('view') : null;

  useEffect(() => {
    const code = new URLSearchParams(search).get('ref');
    if ((pathname === '/' || pathname === '/register') && code !== null) saveDraft(code.slice(0, 255));
  }, [pathname, search]);

  useEffect(() => { void restoreSession().catch(() => undefined); }, []);
  useEffect(() => {
    const target = hash && document.getElementById(hash.slice(1));
    if (target) target.scrollIntoView();
    else window.scrollTo(0, 0);
  }, [pathname, hash, anchorNavigationKey]);

  return <>
    <header className="site-header">
      <div className="site-inner header-inner">
        <Wordmark />
        <nav className="header-nav" aria-label="Основная навигация">
          {sections.map(section => <Link key={section.hash} className="nav-link" to={'/' + section.hash}
            aria-current={pathname === '/' && hash === section.hash ? 'location' : undefined}>
            {section.label}
          </Link>)}
          {signedIn && <Link className="nav-link" to="/dashboard?view=support" aria-current={view === 'support' ? 'page' : undefined}>
            Поддержка
          </Link>}
          {admin && <Link className="nav-link" to="/dashboard?view=admin" aria-current={view === 'admin' ? 'page' : undefined}>
            Админка
          </Link>}
        </nav>
        <div className="header-actions">
          {!signedIn && <NavLink className="nav-link" to="/login">Войти</NavLink>}
          <div className="header-menu">
            <Menu position="bottom-end" width={242}>
              <Menu.Target>
                <ActionIcon aria-label="Меню сайта" variant="subtle" size={40}><MenuIcon size={22} /></ActionIcon>
              </Menu.Target>
              <Menu.Dropdown>
                {sections.map(section => <Menu.Item key={section.hash} component={Link} to={'/' + section.hash}>
                  {section.label}
                </Menu.Item>)}
                {signedIn && <Menu.Item component={Link} to="/dashboard?view=support"
                  aria-current={view === 'support' ? 'page' : undefined}>Поддержка</Menu.Item>}
                {admin && <Menu.Item component={Link} to="/dashboard?view=admin"
                  aria-current={view === 'admin' ? 'page' : undefined}>Админка</Menu.Item>}
                {!signedIn && <Menu.Item component={Link} to="/login">Войти</Menu.Item>}
              </Menu.Dropdown>
            </Menu>
          </div>
          <Button className="header-cta" size="sm" component={Link} to={signedIn ? '/dashboard' : '/register'}>
            {signedIn ? 'Кабинет' : 'Подключить VPN'}
          </Button>
        </div>
      </div>
    </header>
    <main className="site-main"><Outlet /></main>
    <footer className="site-footer">
      <div className="site-inner footer-inner">
        <div className="footer-brand">
          <Wordmark />
          <span>VPN-сервис</span>
        </div>
        <nav className="footer-nav" aria-label="Навигация в подвале">
          {sections.map(section => <Link key={section.hash} to={'/' + section.hash}>{section.label}</Link>)}
          <Link to={signedIn ? '/dashboard' : '/login'}>{signedIn ? 'Личный кабинет' : 'Войти'}</Link>
        </nav>
      </div>
    </footer>
  </>;
}

function SubscriptionInstructions() {
  const dashboard = useGetDashboard();
  const { subscription, awaitingFirstActivation } = useSubscriptionConnection(dashboard.data?.subscriptions[0]?.id);
  const url = subscription.data?.connectionUrl;
  if (!url || awaitingFirstActivation || dashboard.isError || subscription.isError) return null;

  return <Group mt="md">
    <InstructionButton url={url}>Инструкция</InstructionButton>
  </Group>;
}

export function Home() {
  const signedIn = useSession() === 'authenticated';
  const destination = signedIn ? '/dashboard' : '/register';
  const action = signedIn ? 'Открыть кабинет' : 'Попробовать бесплатно';

  return <>
    <section className="hero">
      <div className="site-inner hero-inner">
        <div className="hero-copy">
          {!signedIn && <p className="trial-offer">
            <Gift size={18} aria-hidden="true" /> 5 дней бесплатно · 20 дней по приглашению
          </p>}
          <h1>Один VPN для <span>всех устройств</span></h1>
          <p className="hero-description">
            Подключите телефон, ноутбук и планшет к Crump по одной подписке. Приглашайте друзей и оплачивайте VPN бонусами
          </p>
          <div className="hero-actions">
            <Button component={Link} to={destination} rightSection={<ArrowRight size={19} />}>
              {action}
            </Button>
            <Link className="hero-details" to="/#start">Как подключиться <ArrowDown size={17} /></Link>
          </div>
        </div>
        <DeviceIllustration />
      </div>
    </section>

    <section id="features" className="features-band" aria-labelledby="features-heading">
      <div className="site-inner">
        <h2 className="section-title" id="features-heading">Почему выбирают <span>Crump</span></h2>
        <div className="features-grid">
          {features.map(({ icon: Icon, title, description, link }) => <article className="feature-card" key={title}>
            <Icon className="feature-icon" size={52} strokeWidth={1.85} aria-hidden="true" />
            <h3>{title}</h3>
            <p>
              {description}
              {link && <Link to={link}>Предложить функцию <ArrowUpRight size={16} /></Link>}
            </p>
          </article>)}
        </div>
      </div>
    </section>

    <section className="site-inner referral-banner" id="referrals" aria-labelledby="referrals-heading">
      <div>
        <p className="referral-label"><UsersRound size={20} aria-hidden="true" /> Реферальная программа</p>
        <h2 id="referrals-heading">Приглашайте друзей и получайте бонусы</h2>
        <p>Отправьте другу ссылку из кабинета. Он получит 20 дней VPN бесплатно, а вы — процент с каждого
          пополнения его баланса. Тратьте бонусы на подписку или выводите их на кошелёк</p>
        <Button component={Link} to={destination} rightSection={<ArrowRight size={18} />}>
          {signedIn ? 'Открыть кабинет' : 'Начать приглашать'}
        </Button>
      </div>
      <div className="referral-levels">
        <strong>3 уровня</strong>
        <p>Друзья тоже могут делиться ссылками. Вы получаете процент с пополнений на всех трёх уровнях приглашений</p>
      </div>
    </section>

    <section id="start" className="start-band" aria-labelledby="start-heading">
      <div className="site-inner">
        <h2 className="section-title" id="start-heading">Как подключить <span>Crump VPN</span></h2>
        <ol className="start-steps">
          <li><h3>Создайте аккаунт</h3>Подтвердите почту, чтобы получить 5 пробных дней. С реферальным кодом — 20 дней</li>
          <li>
            <h3>Добавьте подписку</h3>
            Скопируйте ссылку из кабинета и добавьте её в VPN-приложение на каждом устройстве
            {signedIn && <SubscriptionInstructions />}
          </li>
          <li>
            <h3>Включите VPN</h3>
            Выберите сервер* и подключитесь. Чтобы продлить доступ, выберите срок и оплатите подписку в кабинете
            <TrafficNote />
          </li>
        </ol>
        <Button component={Link} to={destination} rightSection={<ArrowRight size={19} />}>
          {action}
        </Button>
      </div>
    </section>
  </>;
}
