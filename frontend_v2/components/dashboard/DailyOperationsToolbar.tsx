'use client';

import React from 'react';
import { Calendar, ChevronLeft, ChevronRight, RotateCcw, Clock, Sparkles } from 'lucide-react';
import { Button } from '@/components/ui/Button';

interface DailyOperationsToolbarProps {
  selectedDate: string; // YYYY-MM-DD
  onDateChange: (date: string) => void;
  shopTimezone?: string;
  onRefresh: () => void;
  isRefreshing: boolean;
}

export const DailyOperationsToolbar: React.FC<DailyOperationsToolbarProps> = ({
  selectedDate,
  onDateChange,
  shopTimezone = 'Asia/Kolkata',
  onRefresh,
  isRefreshing,
}) => {
  const getTodayStr = () => new Date().toLocaleDateString('en-CA');
  const isToday = selectedDate === getTodayStr();

  const handleStepDay = (days: number) => {
    const d = new Date(selectedDate);
    d.setDate(d.getDate() + days);
    onDateChange(d.toLocaleDateString('en-CA'));
  };

  const formattedDisplayDate = React.useMemo(() => {
    try {
      const [year, month, day] = selectedDate.split('-').map(Number);
      const d = new Date(year, month - 1, day);
      return d.toLocaleDateString('en-IN', {
        weekday: 'short',
        month: 'short',
        day: 'numeric',
        year: 'numeric',
      });
    } catch {
      return selectedDate;
    }
  }, [selectedDate]);

  return (
    <div className="bg-white rounded-2xl border border-owner-border p-3.5 sm:p-4 shadow-xs flex flex-col md:flex-row md:items-center justify-between gap-3">
      {/* Date Navigation */}
      <div className="flex flex-wrap items-center gap-2">
        <div className="flex items-center rounded-xl border border-owner-border bg-owner-canvas/40 p-0.5">
          <Button
            variant="ghost"
            size="sm"
            onClick={() => handleStepDay(-1)}
            className="h-8 px-2 text-owner-muted hover:text-owner-heading"
            title="Previous Day"
          >
            <ChevronLeft className="w-4 h-4" />
          </Button>

          <div className="px-3 py-1 flex items-center gap-2 text-xs font-bold text-owner-heading">
            <Calendar className="w-3.5 h-3.5 text-brand-plum" />
            <span>{formattedDisplayDate}</span>
            {isToday && (
              <span className="text-[10px] uppercase tracking-wider px-1.5 py-0.2 bg-brand-blush text-brand-plum rounded font-extrabold">
                Today
              </span>
            )}
          </div>

          <Button
            variant="ghost"
            size="sm"
            onClick={() => handleStepDay(1)}
            className="h-8 px-2 text-owner-muted hover:text-owner-heading"
            title="Next Day"
          >
            <ChevronRight className="w-4 h-4" />
          </Button>
        </div>

        {!isToday && (
          <Button
            variant="outline"
            size="sm"
            onClick={() => onDateChange(getTodayStr())}
            className="text-xs h-8 font-semibold text-brand-plum border-brand-plum/30 hover:bg-brand-blush"
          >
            Jump to Today
          </Button>
        )}

        <input
          type="date"
          value={selectedDate}
          onChange={(e) => e.target.value && onDateChange(e.target.value)}
          className="text-xs border border-owner-border rounded-xl px-2.5 py-1.5 bg-white text-owner-heading focus:outline-none focus:ring-1 focus:ring-brand-plum"
        />
      </div>

      {/* Meta & Refresh Action */}
      <div className="flex items-center justify-between md:justify-end gap-3 pt-2 md:pt-0 border-t md:border-t-0 border-owner-border">
        <div className="flex items-center gap-1.5 text-xs text-owner-muted">
          <Clock className="w-3.5 h-3.5 text-owner-muted" />
          <span>Shop Zone:</span>
          <span className="font-semibold text-owner-heading bg-owner-canvas px-2 py-0.5 rounded-md border border-owner-border text-[11px]">
            {shopTimezone}
          </span>
        </div>

        <Button
          variant="outline"
          size="sm"
          onClick={onRefresh}
          disabled={isRefreshing}
          className="h-8 text-xs font-semibold gap-1.5 text-owner-heading border-owner-border hover:bg-owner-canvas"
        >
          <RotateCcw className={`w-3.5 h-3.5 ${isRefreshing ? 'animate-spin text-brand-plum' : ''}`} />
          <span>Refresh Operations</span>
        </Button>
      </div>
    </div>
  );
};
