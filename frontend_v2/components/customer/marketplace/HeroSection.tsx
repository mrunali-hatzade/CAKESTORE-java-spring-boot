'use client';

import React, { useState, useEffect } from 'react';
import Image from 'next/image';
import Link from 'next/link';
import { Sparkles, ShieldCheck, Heart, Clock, Store, Award } from 'lucide-react';
import { SearchBar } from '@/components/common/SearchBar';
import { CategoryPills, CategoryOption } from './CategoryPills';
import { storefrontApi } from '@/lib/api/storefront';
import { PopularCity, StorefrontStats } from '@/types/shop';

interface HeroSectionProps {
  onSearch: (params: {
    search: string;
    location: string;
    latitude?: number;
    longitude?: number;
    radiusKm?: number;
  }) => void;
  activeCategory: string;
  onSelectCategory: (category: CategoryOption) => void;
  selectedLocation: string;
  onSelectLocation: (location: string) => void;
}

export const HeroSection: React.FC<HeroSectionProps> = ({
  onSearch,
  activeCategory,
  onSelectCategory,
  selectedLocation,
  onSelectLocation,
}) => {
  const [popularCities, setPopularCities] = useState<PopularCity[]>([]);
  const [stats, setStats] = useState<StorefrontStats | null>(null);

  useEffect(() => {
    let isMounted = true;
    storefrontApi
      .getPopularCities(8)
      .then((cities) => {
        if (isMounted && Array.isArray(cities) && cities.length > 0) {
          setPopularCities(cities);
        }
      })
      .catch(() => {});

    storefrontApi
      .getStorefrontStats()
      .then((data) => {
        if (isMounted && data) {
          setStats(data);
        }
      })
      .catch(() => {
        // Safe failover: stats stay null; never fabricate statistics
      });

    return () => {
      isMounted = false;
    };
  }, []);

  const verifiedCount = stats?.verifiedBakeries ?? 0;
  const activeCount = stats?.activeBakeries ?? 0;

  return (
    <section className="relative isolate overflow-hidden bg-brand-cream-light pt-8 sm:pt-12 pb-14 sm:pb-20 px-4 sm:px-6 lg:px-8 border-b border-brand-border/60">
      {/* Background Bakers & Cake Kitchen Artwork */}
      <div className="absolute inset-0 z-0 pointer-events-none">
        <Image
          src="/marketplace-hero-bakers.jpg"
          alt="Artisanal bakers preparing custom celebration cakes in Indian bakery kitchens"
          fill
          priority
          sizes="100vw"
          className="object-cover object-right sm:object-center opacity-65 transition-opacity duration-1000"
        />
        {/* Soft Warm Cream Gradient Overlay for crisp editorial text legibility */}
        <div className="absolute inset-0 bg-gradient-to-r from-brand-cream-light via-brand-cream-light/95 sm:via-brand-cream-light/90 to-transparent" />
        <div className="absolute inset-0 bg-gradient-to-b from-brand-cream-light/70 via-transparent to-brand-cream-light" />
      </div>

      <div className="relative z-10 max-w-5xl mx-auto text-center space-y-6">
        {/* Top Baker Recruitment Badge with subtle floating motion */}
        <div className="flex flex-wrap items-center justify-center gap-2 sm:gap-3 animate-fade-in-up">
          <Link
            href="/onboarding"
            className="inline-flex items-center gap-2 px-4 py-1.5 rounded-full bg-brand-plum text-white text-xs font-bold hover:bg-brand-plum-hover transition-all duration-300 shadow-soft hover:shadow-elevated hover:-translate-y-0.5 group"
          >
            <Store className="w-3.5 h-3.5 text-brand-blush" />
            <span>Are you a baker? Grow your business with 0% commission</span>
            <span className="hidden sm:inline bg-white/20 px-2 py-0.5 rounded-full text-[10px] group-hover:translate-x-1 transition-transform">
              Register Free &rarr;
            </span>
          </Link>

          {/* Genuine DB-backed count badge. Omitted if zero or loading per Real-Data policy */}
          {verifiedCount > 0 ? (
            <div className="hidden sm:inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full bg-white/90 border border-brand-border/80 text-brand-espresso text-xs font-semibold shadow-2xs backdrop-blur-xs">
              <Sparkles className="w-3.5 h-3.5 text-brand-plum animate-pulse" />
              <span>{verifiedCount} Verified {verifiedCount === 1 ? 'Home Baker & Studio' : 'Home Bakers & Studios'}</span>
            </div>
          ) : activeCount > 0 ? (
            <div className="hidden sm:inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full bg-white/90 border border-brand-border/80 text-brand-espresso text-xs font-semibold shadow-2xs backdrop-blur-xs">
              <Sparkles className="w-3.5 h-3.5 text-brand-plum animate-pulse" />
              <span>{activeCount} Active {activeCount === 1 ? 'Neighborhood Baker' : 'Neighborhood Bakers'}</span>
            </div>
          ) : null}
        </div>

        {/* Hero Title & Subhead with staggered entrance */}
        <div className="space-y-3 max-w-4xl mx-auto animate-fade-in-up">
          <h1 className="text-4xl sm:text-5xl lg:text-6xl font-serif font-bold tracking-tight text-brand-espresso leading-[1.14]">
            Celebrations Begin with <br className="hidden sm:inline" />
            <span className="text-brand-plum italic">Exceptional Cakes</span>
          </h1>

          <p className="text-sm sm:text-base lg:text-lg text-brand-muted max-w-2xl mx-auto font-normal leading-relaxed">
            Discover verified neighborhood home bakers, custom wedding studios, and artisan patisseries. Order fresh to your doorstep with custom piping messages, serving guides, and eggless options.
          </p>
        </div>

        {/* Central Search Bar */}
        <div className="pt-2 max-w-2xl mx-auto animate-fade-in-up">
          <SearchBar
            initialLocation={selectedLocation}
            onSearch={onSearch}
            className="shadow-elevated rounded-2xl hover:shadow-glow transition-shadow duration-300"
          />
        </div>

        {/* Quick Popular City Selector Pills */}
        {popularCities.length > 0 && (
          <div className="pt-1 flex flex-wrap items-center justify-center gap-1.5 sm:gap-2 text-xs text-brand-muted animate-fade-in">
            <span className="font-bold text-brand-espresso mr-1 text-[11px] uppercase tracking-wider">
              Popular Cities:
            </span>
            {popularCities.map((pc) => {
              const isSelected = selectedLocation.toLowerCase() === pc.cityName.toLowerCase();
              return (
                <button
                  key={pc.cityName}
                  type="button"
                  onClick={() => {
                    onSelectLocation(pc.cityName);
                    onSearch({ search: '', location: pc.cityName });
                  }}
                  className={`px-3 py-1 rounded-full text-xs transition-all duration-200 border font-medium hover:-translate-y-0.5 ${
                    isSelected
                      ? 'bg-brand-plum text-white border-brand-plum font-bold shadow-soft scale-102'
                      : 'bg-white/95 hover:bg-brand-blush text-brand-espresso border-brand-border/80 hover:border-brand-plum/40 shadow-2xs hover:shadow-xs'
                  }`}
                >
                  <span>{pc.cityName}</span>
                  <span className="opacity-70 text-[10px] ml-1 font-mono">({pc.activeBakeryCount})</span>
                </button>
              );
            })}
          </div>
        )}

        {/* Curated Category Filter Pills */}
        <div className="pt-2 flex justify-center">
          <CategoryPills
            activeCategory={activeCategory}
            onSelectCategory={onSelectCategory}
          />
        </div>

        {/* Trust Badges under Hero */}
        <div className="pt-6 border-t border-brand-border/60 flex flex-wrap items-center justify-center gap-3 sm:gap-8 text-xs text-brand-muted font-medium">
          <span className="flex items-center gap-2 bg-white/85 px-3.5 py-1.5 rounded-full border border-brand-border/60 shadow-2xs hover:shadow-xs hover:-translate-y-0.5 transition-all duration-200">
            <ShieldCheck className="w-4 h-4 text-emerald-600" />
            <span className="font-semibold text-brand-espresso">FSSAI Certified Kitchens</span>
          </span>
          <span className="flex items-center gap-2 bg-white/85 px-3.5 py-1.5 rounded-full border border-brand-border/60 shadow-2xs hover:shadow-xs hover:-translate-y-0.5 transition-all duration-200">
            <Heart className="w-4 h-4 text-rose-500 fill-rose-500/20" />
            <span className="font-semibold text-brand-espresso">100% Baked to Order</span>
          </span>
          <span className="flex items-center gap-2 bg-white/85 px-3.5 py-1.5 rounded-full border border-brand-border/60 shadow-2xs hover:shadow-xs hover:-translate-y-0.5 transition-all duration-200">
            <Clock className="w-4 h-4 text-amber-600" />
            <span className="font-semibold text-brand-espresso">Direct Kitchen Delivery</span>
          </span>
          <span className="flex items-center gap-2 bg-white/85 px-3.5 py-1.5 rounded-full border border-brand-border/60 shadow-2xs hover:shadow-xs hover:-translate-y-0.5 transition-all duration-200">
            <Award className="w-4 h-4 text-brand-plum" />
            <span className="font-semibold text-brand-espresso">0% Platform Surcharge</span>
          </span>
        </div>
      </div>
    </section>
  );
};
