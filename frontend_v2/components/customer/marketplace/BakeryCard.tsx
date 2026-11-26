'use client';

import React, { useState, useMemo } from 'react';
import Link from 'next/link';
import Image from 'next/image';
import { MapPin, Store, Star, ArrowRight, Clock, ShieldCheck, Navigation } from 'lucide-react';
import { Shop } from '@/types/shop';
import { Card } from '@/components/ui/Card';
import { getSafeImageUrl, FALLBACK_BAKERY_COVER } from '@/lib/utils/image';

interface BakeryCardProps {
  shop: Shop;
  isSelected?: boolean;
  onMouseEnter?: () => void;
  onMouseLeave?: () => void;
  onSelect?: () => void;
}

export const BakeryCard: React.FC<BakeryCardProps> = ({
  shop,
  isSelected = false,
  onMouseEnter,
  onMouseLeave,
  onSelect,
}) => {
  const [coverSrc, setCoverSrc] = useState(() =>
    getSafeImageUrl(shop.coverImageUrl || shop.imageUrl, FALLBACK_BAKERY_COVER)
  );

  const directionsUrl = useMemo(() => {
    if (shop.latitude && shop.longitude && !isNaN(shop.latitude) && !isNaN(shop.longitude)) {
      return `https://www.google.com/maps/dir/?api=1&destination=${shop.latitude},${shop.longitude}`;
    }
    const fullAddr = [shop.addressLine1 || shop.address, shop.area, shop.city, shop.state, shop.pincode]
      .filter(Boolean)
      .join(', ');
    if (fullAddr.trim()) {
      return `https://www.google.com/maps/dir/?api=1&destination=${encodeURIComponent(fullAddr)}`;
    }
    return null;
  }, [shop.latitude, shop.longitude, shop.addressLine1, shop.address, shop.area, shop.city, shop.state, shop.pincode]);

  const hasRating = Boolean(shop.averageRating || shop.rating);
  const ratingValue = (shop.averageRating || shop.rating || 0).toFixed(1);
  const reviewCount = shop.totalReviews || shop.reviewCount;

  return (
    <Card
      onMouseEnter={onMouseEnter}
      onMouseLeave={onMouseLeave}
      onClick={onSelect}
      className={`h-full flex flex-col overflow-hidden border border-brand-border/80 bg-white group p-0 rounded-2xl transition-all duration-200 hover:shadow-elevated hover:border-brand-plum/30 hover:-translate-y-1 ${
        isSelected ? 'ring-2 ring-brand-plum shadow-elevated scale-[1.01]' : ''
      }`}
    >
      {/* 1. Compact Cover Image */}
      <div className="relative h-36 sm:h-40 w-full overflow-hidden bg-brand-cream shrink-0">
        <Image
          src={coverSrc}
          alt={shop.businessName}
          fill
          sizes="(max-width: 640px) 100vw, (max-width: 1024px) 50vw, 25vw"
          className="object-cover object-center group-hover:scale-105 transition-transform duration-500 ease-out"
          onError={() => setCoverSrc(FALLBACK_BAKERY_COVER)}
        />
        {/* Subtle top vignette for badge contrast */}
        <div className="absolute inset-x-0 top-0 h-12 bg-gradient-to-b from-black/45 to-transparent pointer-events-none" />

        {/* Compact Badges Row */}
        <div className="absolute top-2.5 left-2.5 right-2.5 flex items-center justify-between pointer-events-none gap-1.5">
          {/* Left Badges */}
          <div className="flex items-center gap-1 flex-wrap">
            {shop.verificationStatus === 'VERIFIED' && (
              <span className="inline-flex items-center gap-0.5 text-[10px] font-semibold px-2 py-0.5 rounded-md bg-white/95 backdrop-blur-md text-emerald-800 shadow-2xs border border-emerald-100">
                <ShieldCheck className="w-3 h-3 text-emerald-600" />
                <span>Verified</span>
              </span>
            )}
            {shop.isPureVeg && (
              <span className="inline-flex items-center text-[9px] font-bold px-1.5 py-0.5 rounded-md bg-emerald-700/90 backdrop-blur-md text-white shadow-2xs">
                🌱 Pure Veg
              </span>
            )}
            {shop.isOpenNow !== undefined && (
              <span className="inline-flex items-center gap-1 text-[9px] font-semibold px-1.5 py-0.5 rounded-md bg-black/60 backdrop-blur-md text-white shadow-2xs">
                <span
                  className={`w-1.5 h-1.5 rounded-full ${
                    shop.isOpenNow ? 'bg-emerald-400 animate-pulse' : 'bg-stone-400'
                  }`}
                />
                <span>{shop.isOpenNow ? 'Open' : 'Closed'}</span>
              </span>
            )}
          </div>

          {/* Right Rating Badge */}
          {hasRating ? (
            <div className="inline-flex items-center gap-1 px-2 py-0.5 rounded-md bg-white/95 backdrop-blur-md text-brand-espresso font-bold text-[11px] shadow-2xs border border-brand-border/40 shrink-0">
              <Star className="w-3 h-3 fill-amber-400 text-amber-500" />
              <span>{ratingValue}</span>
              {reviewCount ? (
                <span className="text-[9px] text-brand-muted font-normal">({reviewCount})</span>
              ) : null}
            </div>
          ) : (
            <div className="inline-flex items-center px-1.5 py-0.5 rounded-md bg-white/90 backdrop-blur-md text-brand-espresso text-[9px] font-medium shadow-2xs border border-brand-border/30 shrink-0">
              <span>New</span>
            </div>
          )}
        </div>
      </div>

      {/* 2. Compact Details Body */}
      <div className="p-3.5 sm:p-4 flex flex-col flex-1 justify-between">
        <div>
          {/* Header with Bakery Avatar & Titles */}
          <div className="flex items-start gap-2.5">
            {/* Bakery Brand Monogram / Logo */}
            <div className="relative w-9 h-9 rounded-xl bg-brand-cream border border-brand-border/70 shadow-2xs overflow-hidden shrink-0 flex items-center justify-center text-brand-plum font-serif font-bold text-sm">
              {shop.logoUrl && !shop.logoUrl.includes('example.com') ? (
                <Image
                  src={shop.logoUrl}
                  alt={shop.businessName}
                  width={36}
                  height={36}
                  className="w-full h-full object-cover"
                />
              ) : (
                <div className="w-full h-full flex items-center justify-center bg-gradient-to-br from-brand-blush to-brand-cream text-brand-plum font-serif font-bold text-sm">
                  {shop.businessName ? shop.businessName.charAt(0) : 'C'}
                </div>
              )}
            </div>

            {/* Name and Location */}
            <div className="min-w-0 flex-1">
              <h3 className="font-serif font-bold text-sm sm:text-base text-brand-espresso group-hover:text-brand-plum transition-colors line-clamp-1 leading-snug">
                {shop.businessName}
              </h3>
              <div className="flex items-center text-[11px] text-brand-muted mt-0.5 gap-1">
                <MapPin className="w-3 h-3 text-brand-plum shrink-0" />
                <span className="truncate">
                  {[shop.area, shop.city].filter(Boolean).join(', ') || shop.city}
                </span>
                {shop.distanceKm != null && (
                  <span className="font-semibold text-brand-plum text-[10px] shrink-0 bg-brand-blush/80 px-1 py-0.2 rounded ml-auto">
                    {shop.distanceKm.toFixed(1)} km
                  </span>
                )}
              </div>
            </div>
          </div>

          {/* Bakery Bio / Specialty Description */}
          <p className="text-[11px] text-brand-espresso/70 mt-2 line-clamp-2 leading-relaxed">
            {shop.businessDescription ||
              shop.description ||
              'Artisanal cakes, cupcakes, and bespoke desserts crafted fresh with premium ingredients.'}
          </p>

          {/* Category Tag & Fulfillment Info */}
          <div className="mt-2.5 pt-2 border-t border-brand-border/50 flex items-center justify-between text-[11px]">
            <span className="inline-flex items-center px-2 py-0.5 rounded-md bg-brand-cream text-brand-espresso/80 text-[10px] font-medium border border-brand-border/40">
              {shop.businessCategory ||
                shop.businessType?.replace(/_/g, ' ') ||
                'Artisanal Bakery'}
            </span>
            {shop.deliveryTimeMinutes ? (
              <span className="text-[10px] text-brand-muted flex items-center gap-1 font-medium">
                <Clock className="w-2.5 h-2.5 text-brand-plum" />
                {shop.deliveryTimeMinutes} mins
              </span>
            ) : (
              <span className="text-[10px] text-brand-muted font-medium">
                Fresh to order
              </span>
            )}
          </div>
        </div>

        {/* 3. Direct Visit Storefront & Google Maps Directions Actions */}
        <div className="mt-3 flex items-center gap-1.5">
          <Link href={`/shop/${shop.id}`} className="flex-1">
            <div className="w-full py-2 px-3 rounded-xl bg-brand-cream-light hover:bg-brand-plum text-brand-plum hover:text-white border border-brand-border/80 hover:border-brand-plum text-xs font-bold transition-all duration-200 flex items-center justify-between group/btn shadow-2xs">
              <span className="inline-flex items-center gap-1.5">
                <Store className="w-3.5 h-3.5 text-brand-plum group-hover/btn:text-white transition-colors" />
                Visit Storefront
              </span>
              <ArrowRight className="w-3 h-3 group-hover/btn:translate-x-1 transition-transform" />
            </div>
          </Link>
          {directionsUrl && (
            <a
              href={directionsUrl}
              target="_blank"
              rel="noopener noreferrer"
              title="Get directions on Google Maps"
              aria-label={`Get directions to ${shop.businessName} on Google Maps`}
              className="inline-flex items-center justify-center p-2 rounded-xl border border-brand-border/80 hover:border-brand-plum text-brand-muted hover:text-brand-plum hover:bg-brand-blush/40 transition-all duration-200 text-xs shrink-0 shadow-2xs"
            >
              <Navigation className="w-3.5 h-3.5" />
            </a>
          )}
        </div>
      </div>
    </Card>
  );
};
