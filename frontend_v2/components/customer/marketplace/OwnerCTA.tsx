import React from 'react';
import Link from 'next/link';
import { Store, ArrowRight, CheckCircle2 } from 'lucide-react';
import { Button } from '@/components/ui/Button';

export const OwnerCTA: React.FC = () => {
  const benefits = [
    '0% commission on marketplace cake orders',
    'Zero upfront setup or listing fees',
    'Independent digital storefront with your own brand identity',
    'Integrated delivery slots & advance order calendar',
    'Direct customer WhatsApp & order fulfillment controls',
    'Instant payout settlement directly to your bank account',
  ];

  return (
    <section id="owner-cta" className="py-16 sm:py-20 px-4 sm:px-6 lg:px-8 max-w-7xl mx-auto w-full">
      <div className="relative rounded-3xl bg-brand-plum text-white overflow-hidden p-8 sm:p-14 lg:p-16 shadow-elevated border border-brand-plum-hover">
        {/* Background decorative elements */}
        <div className="absolute top-0 right-0 -mr-20 -mt-20 w-96 h-96 bg-rose-500/15 rounded-full blur-3xl pointer-events-none animate-pulse-subtle" />
        <div className="absolute bottom-0 left-0 -ml-20 -mb-20 w-96 h-96 bg-amber-500/15 rounded-full blur-3xl pointer-events-none animate-pulse-subtle" />
        <div className="absolute top-1/2 left-1/2 -translate-x-1/2 -translate-y-1/2 w-full h-full bg-[radial-gradient(#fff_1px,transparent_1px)] [background-size:24px_24px] opacity-5 pointer-events-none" />

        <div className="relative z-10 max-w-3xl">
          <div className="inline-flex items-center gap-2 px-3.5 py-1.5 rounded-full bg-white/15 text-rose-200 text-xs font-semibold uppercase tracking-wider mb-5 backdrop-blur-xs border border-white/20 hover:-translate-y-0.5 transition-transform">
            <Store className="w-3.5 h-3.5 text-rose-300 animate-pulse" />
            <span>0% Commission • For Bakery Owners</span>
          </div>

          <h2 className="text-3xl sm:text-4xl lg:text-5xl font-serif font-bold text-white tracking-tight leading-tight">
            Are you a baker? Grow your business with <span className="text-amber-300 italic">0% commission</span>.
          </h2>

          <p className="mt-4 text-sm sm:text-base text-rose-100 font-light leading-relaxed">
            Stop relying on chaotic WhatsApp chats and paper notebooks. CakeStore equips boutique cake artists, home bakers, and gourmet patisseries with automated delivery slot reservation, structured orders, and online catalogs.
          </p>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-3.5 mt-8 text-xs sm:text-sm text-rose-100">
            {benefits.map((b, i) => (
              <div key={i} className="flex items-start gap-2.5 group hover:text-white transition-colors">
                <CheckCircle2 className="w-4 h-4 text-emerald-300 shrink-0 mt-0.5 group-hover:scale-110 transition-transform" />
                <span className="leading-snug">{b}</span>
              </div>
            ))}
          </div>

          <div className="mt-10 flex flex-wrap items-center gap-4">
            <Link href="/onboarding">
              <Button size="lg" className="bg-white text-brand-plum hover:bg-rose-50 shadow-md hover:shadow-elevated hover:-translate-y-0.5 font-bold px-7 py-3 rounded-xl active:scale-95 transition-all group">
                Register Your Bakery Free <ArrowRight className="w-4 h-4 ml-1.5 group-hover:translate-x-1 transition-transform" />
              </Button>
            </Link>
            <Link href="/login">
              <Button variant="ghost" size="lg" className="text-white hover:bg-white/10 border border-white/20 font-medium px-6 py-3 rounded-xl active:scale-95 transition-all">
                Existing Owner Sign In
              </Button>
            </Link>
          </div>
        </div>
      </div>
    </section>
  );
};
