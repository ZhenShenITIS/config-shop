import { ActionIcon, Button, Menu } from '@mantine/core';
import { ArrowRight, Laptop, Menu as MenuIcon, Send, ShieldCheck, Smartphone, Wallet } from 'lucide-react';
import { useEffect } from 'react';
import { Link, NavLink, Outlet, useLocation } from 'react-router';
import { restoreSession, useSession } from './api/http';

const features = [
  {
    icon: Smartphone,
    title: 'Подключение в Happ',
    description: 'Откройте ссылку из кабинета в Happ или импортируйте её из буфера обмена.',
  },
  {
    icon: Wallet,
    title: 'Управление подпиской',
    description: 'Следите за сроком действия и трафиком, пополняйте баланс и продлевайте подписку.',
  },
  {
    icon: Send,
    title: 'Привязка Telegram',
    description: 'Свяжите аккаунт с Telegram-ботом по коду из личного кабинета.',
  },
];

function Wordmark() {
  return <Link className="wordmark" to="/" aria-label="Crump — главная">
    <span className="brand-icon" aria-hidden="true"><ShieldCheck size={23} strokeWidth={2} /></span>
    Crump
  </Link>;
}

export function Layout() {
  const signedIn = useSession() === 'authenticated';
  const { pathname, hash } = useLocation();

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
      <div className="closing-copy">
        <ShieldCheck className="closing-icon" aria-hidden="true" size={58} strokeWidth={1.45} />
        <h2>{signedIn ? <>Управляйте<br /><span>подключением</span></> : <>Попробуйте<br /><span>Crump VPN</span></>}</h2>
      </div>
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
        <div className="hero-visual" aria-hidden="true">
          <div className="hero-orbit orbit-outer" />
          <div className="hero-orbit orbit-inner" />
          <div className="hero-symbol"><ShieldCheck strokeWidth={1.35} /></div>
          <div className="hero-node node-phone"><Smartphone strokeWidth={1.55} /></div>
          <div className="hero-node node-laptop"><Laptop strokeWidth={1.55} /></div>
          <div className="hero-node node-telegram"><Send strokeWidth={1.55} /></div>
        </div>
      </div>
    </section>

    <section id="features" className="features-band" aria-labelledby="features-heading">
      <div className="site-inner">
        <h2 className="section-title" id="features-heading">Всё для <span>подключения</span></h2>
        <div className="features-grid">
          {features.map(({ icon: Icon, title, description }) => <article className="feature-card" key={title}>
            <span className="tile-icon" aria-hidden="true"><Icon size={28} strokeWidth={1.7} /></span>
            <h3>{title}</h3>
            <p>{description}</p>
          </article>)}
        </div>
      </div>
    </section>

    <TrialBanner />
  </>;
}
