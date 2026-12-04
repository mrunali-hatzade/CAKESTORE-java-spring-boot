'use client';

import React from 'react';
import {
  Clock,
  CheckCircle2,
  XCircle,
  Ban,
  AlertTriangle,
  Loader2,
  Banknote,
} from 'lucide-react';

interface RefundStatusBadgeProps {
  status: string;
}

const STATUS_CONFIG: Record<
  string,
  { label: string; classes: string; icon: React.ComponentType<{ className?: string }> }
> = {
  REQUESTED: {
    label: 'Requested',
    classes: 'bg-amber-50 text-amber-800 border-amber-300',
    icon: Clock,
  },
  APPROVED: {
    label: 'Approved',
    classes: 'bg-blue-50 text-blue-800 border-blue-300',
    icon: CheckCircle2,
  },
  PROCESSING: {
    label: 'Processing',
    classes: 'bg-indigo-50 text-indigo-800 border-indigo-300',
    icon: Loader2,
  },
  PARTIALLY_SETTLED: {
    label: 'Partially Settled',
    classes: 'bg-purple-50 text-purple-800 border-purple-300',
    icon: Banknote,
  },
  SETTLED: {
    label: 'Settled',
    classes: 'bg-emerald-50 text-emerald-800 border-emerald-300',
    icon: CheckCircle2,
  },
  FAILED: {
    label: 'Failed',
    classes: 'bg-rose-50 text-rose-800 border-rose-300',
    icon: AlertTriangle,
  },
  REJECTED: {
    label: 'Rejected',
    classes: 'bg-slate-100 text-slate-700 border-slate-300',
    icon: XCircle,
  },
  CANCELLED: {
    label: 'Cancelled',
    classes: 'bg-stone-100 text-stone-600 border-stone-300',
    icon: Ban,
  },
};

export const RefundStatusBadge: React.FC<RefundStatusBadgeProps> = ({ status }) => {
  const normalized = (status || '').toUpperCase();
  const cfg = STATUS_CONFIG[normalized] || {
    label: normalized || 'Unknown',
    classes: 'bg-slate-100 text-slate-700 border-slate-300',
    icon: Clock,
  };
  const Icon = cfg.icon;

  return (
    <span
      className={`inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-[11px] font-bold border ${cfg.classes}`}
    >
      <Icon className="w-3 h-3 shrink-0" />
      <span>{cfg.label}</span>
    </span>
  );
};
