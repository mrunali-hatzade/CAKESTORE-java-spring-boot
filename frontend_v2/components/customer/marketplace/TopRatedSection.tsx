'use client';

import React from 'react';
import { Star } from 'lucide-react';
import { Shop } from '@/types/shop';
import { BakeryCard } from './BakeryCard';
import { Card } from '@/components/ui/Card';

interface TopRatedSectionProps {
  shops: Shop[];
  isLoading: boolean;
  error: string | null;
  title?: string;
  subtitle?: string;
}

const TopRatedSkeleton = () => (
  <Card className="h-full flex flex-col overflow-hidden border border-brand-border/70 bg-white p-0 rounded-2xl animate-pulse shadow-sm">
    <div className="h-36 sm:h-40 w-full bg-brand-cream/80 relative" />
    <div className="p-3.5 sm:p-4 flex flex-col flex-1 space-y-2.5">
      <div className="flex items-start gap-2.5">
        <div className="w-9 h-9 rounded-xl bg-brand-cream/80 shrink-0" />
        <div className="flex-1 space-y-1.5">
          <div className="h-3.5 bg-brand-cream/80 rounded-md w-3/4" />
          <div className="h-2.5 bg-brand-cream/60 rounded-md w-1/2" />
        </div>
      </div>
      <div className="h-6 bg-brand-cream/40 rounded-lg w-full mt-1" />
      <div className="h-8 bg-brand-cream/60 rounded-lg w-full mt-2" />
    </div>
  </Card>
);

export const TopRatedSection: React.FC<TopRatedSectionProps> = ({
  shops,
  isLoading,
  error,
  title = 'Top Rated Bakeries',
  subtitle = 'Verified kitchens with outstanding customer ratings and rave reviews in your area',
}) => {
  if (error) {
    return null; // Fail gracefully without breaking the layout
  }

  if (!isLoading && shops.length === 0) {
    return null; // Do not show section if no top rated bakeries exist for this filter
  }

  return (
    <section className="py-8 px-4 sm:px-6 lg:px-8 max-w-7xl mx-auto w-full">
      <div className="flex flex-col sm:flex-row sm:items-end justify-between gap-3 mb-6 animate-fade-in-up">
        <div>
          <div className="flex items-center gap-2 mb-1.5">
            <span className="inline-flex items-center gap-1.5 text-xs font-bold px-3 py-1 rounded-full bg-amber-50 border border-amber-200/80 text-amber-800 shadow-2xs hover:shadow-xs hover:-translate-y-0.5 transition-all duration-200">
              <Star className="w-3.5 h-3.5 fill-amber-400 text-amber-500 animate-pulse" />
              <span>Highest Rated</span>
            </span>
          </div>
          <h2 className="text-2xl sm:text-3xl font-serif font-bold text-brand-espresso tracking-tight">
            {title}
          </h2>
          {subtitle && (
            <p className="text-xs sm:text-sm text-brand-muted mt-1 max-w-xl">{subtitle}</p>
          )}
        </div>
      </div>

      {isLoading ? (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4 sm:gap-5">
          {Array.from({ length: 4 }).map((_, idx) => (
            <TopRatedSkeleton key={idx} />
          ))}
        </div>
      ) : (
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4 sm:gap-5">
          {shops.map((shop) => (
            <BakeryCard key={shop.id} shop={shop} />
          ))}
        </div>
      )}
    </section>
  );
};
