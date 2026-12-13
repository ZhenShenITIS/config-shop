import { ActionIcon, Button, Menu } from '@mantine/core';
import { ArrowRight, CalendarClock, Menu as MenuIcon, Send, Smartphone } from 'lucide-react';
import { useEffect } from 'react';
import { Link, NavLink, Outlet, useLocation } from 'react-router';
import { saveDraft } from './referral-storage';
import { useGetMe } from './api/generated/configShop';
import { restoreSession, useSession } from './api/http';
import logoUrl from './assets/logo-snowflake.svg?no-inline';

const features = [
  {
    icon: Smartphone,
    title: 'Подключение по ссылке',
    description: 'Импортируйте ссылку из кабинета в VPN-клиент с поддержкой подписок. Количество устройств не ограничено.',
  },
  {
    icon: CalendarClock,
    title: 'Управление доступом',
    description: 'Следите за сроком действия и трафиком, пополняйте баланс и продлевайте доступ.',
  },
  {
    icon: Send,
    title: 'Привязка Telegram',
    description: 'Свяжите аккаунт с Telegram-ботом по коду из личного кабинета.',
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
  const { pathname, hash, search } = useLocation();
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
  }, [pathname, hash]);

  return <>
    <header className="site-header">
      <div className="site-inner header-inner">
        <Wordmark />
        <nav className="header-nav" aria-label="Основная навигация">
          <Link className="nav-link" to="/#features"
            aria-current={pathname === '/' && hash === '#features' ? 'location' : undefined}>
            Возможности
          </Link>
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
            <Menu position="bottom-end" width={184}>
              <Menu.Target>
                <ActionIcon aria-label="Меню сайта" variant="subtle" size={40}><MenuIcon size={22} /></ActionIcon>
              </Menu.Target>
              <Menu.Dropdown>
                <Menu.Item component={Link} to="/#features">Возможности</Menu.Item>
                {signedIn && <Menu.Item component={Link} to="/dashboard?view=support"
                  aria-current={view === 'support' ? 'page' : undefined}>Поддержка</Menu.Item>}
                {admin && <Menu.Item component={Link} to="/dashboard?view=admin"
                  aria-current={view === 'admin' ? 'page' : undefined}>Админка</Menu.Item>}
                {!signedIn && <Menu.Item component={Link} to="/login">Войти</Menu.Item>}
              </Menu.Dropdown>
            </Menu>
          </div>
          <Button className="header-cta" size="sm" component={Link} to={signedIn ? '/dashboard' : '/register'}>
            {signedIn ? 'Кабинет' : 'Попробовать'}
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
          <Link to="/#features">Возможности</Link>
          <Link to={signedIn ? '/dashboard' : '/login'}>{signedIn ? 'Личный кабинет' : 'Войти'}</Link>
        </nav>
      </div>
    </footer>
  </>;
}

function TrialBanner() {
  const signedIn = useSession() === 'authenticated';

  return <section className="closing-band">
    <div className="site-inner closing-banner">
      <h2>{signedIn ? <>Управляйте<br /><span>подключением</span></> : <>Попробуйте<br /><span>Crump VPN</span></>}</h2>
      <Button className="closing-button" component={Link} to={signedIn ? '/dashboard' : '/register'}
        rightSection={<ArrowRight size={18} />}>
        {signedIn ? 'Открыть кабинет' : 'Создать аккаунт'}
      </Button>
    </div>
  </section>;
}

export function Home() {
  const signedIn = useSession() === 'authenticated';

  return <>
    <section className="hero">
      <div className="site-inner hero-inner">
        <div className="hero-copy">
          <p className="eyebrow">VPN-сервис Crump</p>
          <h1>Подключайтесь <span>через Crump</span></h1>
          <p className="hero-description">Попробуйте VPN-подписку и управляйте подключением в личном кабинете.</p>
          <div className="hero-actions">
            <Button component={Link} to={signedIn ? '/dashboard' : '/register'} rightSection={<ArrowRight size={18} />}>
              {signedIn ? 'Открыть кабинет' : 'Создать аккаунт'}
            </Button>
            <Button component={Link} to={signedIn ? '/#features' : '/login'} variant="outline">
              {signedIn ? 'Возможности' : 'Войти'}
            </Button>
          </div>
        </div>
        <div className="hero-visual">
          <img className="hero-logo" src={logoUrl} alt="" width={288} height={288} />
        </div>
      </div>
    </section>

    <section id="features" className="features-band" aria-labelledby="features-heading">
      <div className="site-inner">
        <h2 className="section-title" id="features-heading">Всё для <span>подключения</span></h2>
        <div className="features-grid">
          {features.map(({ icon: Icon, title, description }) => <article className="feature-card" key={title}>
            <Icon className="tile-icon" size={28} strokeWidth={1.75} aria-hidden="true" />
            <h3>{title}</h3>
            <p>{description}</p>
          </article>)}
        </div>
      </div>
    </section>

    <TrialBanner />
  </>;
}
