import { Laptop, Monitor, Smartphone } from 'lucide-react';
import paperUrl from './assets/crump-paper.svg';

export function DeviceIllustration() {
  return <div className="hero-visual" aria-hidden="true">
    <div className="device-orbit" />
    <img className="hero-paper" src={paperUrl} alt="" width={544} height={544} />
    <span className="device device-laptop"><Laptop /></span>
    <span className="device device-phone"><Smartphone /></span>
    <span className="device device-monitor"><Monitor /></span>
  </div>;
}
