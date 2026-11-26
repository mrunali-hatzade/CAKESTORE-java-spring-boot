'use client';

import React, { useState } from 'react';
import { Mail, Phone, Clock, Send, CheckCircle2, Sparkles, MessageSquare } from 'lucide-react';
import { Navbar } from '@/components/common/Navbar';
import { Footer } from '@/components/common/Footer';
import { Card } from '@/components/ui/Card';
import { Button } from '@/components/ui/Button';
import { Input } from '@/components/ui/Input';
import { Textarea } from '@/components/ui/Textarea';
import { communicationApi } from '@/lib/api/communication';

export default function ContactPage() {
  const [submitted, setSubmitted] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const [form, setForm] = useState({
    name: '',
    email: '',
    phone: '',
    subject: 'Order Assistance',
    message: '',
  });

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSubmitting(true);
    setErrorMessage(null);
    try {
      await communicationApi.submitContactEnquiry({
        name: form.name,
        email: form.email,
        phone: form.phone || undefined,
        subject: form.subject,
        message: form.message,
      });
      setSubmitted(true);
    } catch (err: any) {
      const errorMsg =
        err?.response?.data?.message ||
        err?.message ||
        'Failed to submit enquiry. Please check your information and try again.';
      setErrorMessage(errorMsg);
    } finally {
      setIsSubmitting(false);
    }
  };

  const channels = [
    {
      icon: MessageSquare,
      label: 'WhatsApp Support',
      value: '+91 98231 00000',
      sub: 'Mon-Sat, 9 AM to 9 PM IST',
      color: 'text-emerald-600',
      bg: 'bg-emerald-50',
    },
    {
      icon: Mail,
      label: 'Email Us',
      value: 'support@cakestore.in',
      sub: 'Replies within 4 hours',
      color: 'text-brand-plum',
      bg: 'bg-brand-blush',
    },
    {
      icon: Phone,
      label: 'Call Us',
      value: '+91 98231 00001',
      sub: 'Mon-Fri, 10 AM to 6 PM IST',
      color: 'text-blue-600',
      bg: 'bg-blue-50',
    },
  ];

  return (
    <div className="min-h-screen bg-brand-cream-light font-sans flex flex-col">
      <Navbar />

      <main className="flex-1 max-w-7xl mx-auto w-full px-4 sm:px-6 lg:px-8 py-12">
        <div className="text-center max-w-3xl mx-auto mb-12 space-y-4 animate-fade-in-up">
          <div className="inline-flex items-center gap-2 px-3.5 py-1.5 rounded-full bg-brand-blush border border-brand-blush-border text-brand-plum text-xs font-semibold shadow-2xs">
            <Sparkles className="w-3.5 h-3.5 animate-pulse text-brand-plum" />
            <span>We are here to help</span>
          </div>
          <h1 className="text-3xl sm:text-4xl lg:text-5xl font-bold font-serif text-brand-espresso tracking-tight">
            Get in Touch with <span className="text-brand-plum italic">CakeStore</span>
          </h1>
          <p className="text-base sm:text-lg text-brand-muted leading-relaxed">
            Have a question about a cake order, want to partner your bakery, or need technical help? Our team responds within a few hours.
          </p>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-5 mb-12">
          {channels.map((c, i) => {
            const Icon = c.icon;
            return (
              <Card
                key={i}
                className="p-6 flex items-start gap-4 border border-brand-border/80 shadow-soft hover:shadow-elevated hover:border-brand-plum/30 hover:-translate-y-1.5 transition-all duration-300 group"
              >
                <div className={`w-11 h-11 rounded-2xl ${c.bg} flex items-center justify-center shrink-0 group-hover:scale-110 transition-transform duration-300 shadow-2xs`}>
                  <Icon className={`w-5 h-5 ${c.color}`} />
                </div>
                <div>
                  <p className="text-xs font-bold uppercase tracking-wider text-brand-muted mb-0.5">{c.label}</p>
                  <p className="text-sm font-bold text-brand-espresso group-hover:text-brand-plum transition-colors">{c.value}</p>
                  <p className="text-xs text-brand-muted mt-1 flex items-center gap-1">
                    <Clock className="w-3.5 h-3.5 text-brand-plum" />{c.sub}
                  </p>
                </div>
              </Card>
            );
          })}
        </div>

        <div className="max-w-2xl mx-auto">
          <Card className="p-8 border border-brand-border/80 shadow-soft hover:shadow-elevated transition-shadow duration-300">
            {submitted ? (
              <div className="text-center py-10 space-y-4 animate-fade-in">
                <div className="w-16 h-16 rounded-full bg-emerald-50 border border-emerald-200 flex items-center justify-center mx-auto shadow-2xs">
                  <CheckCircle2 className="w-8 h-8 text-emerald-600" />
                </div>
                <h2 className="text-xl font-bold font-serif text-brand-espresso">Message Sent!</h2>
                <p className="text-sm text-brand-muted">Thank you for reaching out. Our team will respond to your message within a few hours.</p>
              </div>
            ) : (
              <form onSubmit={handleSubmit} className="space-y-5">
                <div className="text-center mb-6">
                  <h2 className="text-xl font-bold font-serif text-brand-espresso">Send Us a Message</h2>
                  <p className="text-xs text-brand-muted mt-1">Fill in the form and we will get back to you shortly</p>
                </div>
                {errorMessage && (
                  <div className="p-3.5 rounded-xl bg-red-50 border border-red-200 text-xs text-red-700 flex items-center justify-between animate-fade-in">
                    <span>{errorMessage}</span>
                    <button
                      type="button"
                      onClick={() => setErrorMessage(null)}
                      className="text-red-500 hover:text-red-700 font-bold ml-2 text-sm leading-none"
                    >
                      ×
                    </button>
                  </div>
                )}
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                  <Input
                    label="Your Name"
                    required
                    placeholder="Priya Deshmukh"
                    value={form.name}
                    onChange={(e) => setForm({ ...form, name: e.target.value })}
                  />
                  <Input
                    label="Email Address"
                    type="email"
                    required
                    placeholder="priya@email.com"
                    value={form.email}
                    onChange={(e) => setForm({ ...form, email: e.target.value })}
                  />
                </div>
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                  <Input
                    label="Phone Number (Optional)"
                    placeholder="+91 98765 43210"
                    value={form.phone}
                    onChange={(e) => setForm({ ...form, phone: e.target.value })}
                  />
                  <div>
                    <label className="block text-xs font-semibold text-brand-espresso mb-1">Topic</label>
                    <select
                      className="w-full text-xs font-medium text-brand-espresso bg-white border border-brand-border rounded-xl px-3 py-2.5 shadow-xs focus:outline-none focus:ring-2 focus:ring-brand-plum/20 cursor-pointer"
                      value={form.subject}
                      onChange={(e) => setForm({ ...form, subject: e.target.value })}
                    >
                      <option value="Order Assistance">Order Assistance</option>
                      <option value="Bakery Partnership">Bakery Partnership (0% commission)</option>
                      <option value="Custom Cake Inquiry">Custom Wedding / Event Cake</option>
                      <option value="Technical Support">Technical Support</option>
                      <option value="Feedback & Suggestions">Feedback &amp; Suggestions</option>
                    </select>
                  </div>
                </div>
                <Textarea
                  label="Your Message"
                  required
                  rows={4}
                  placeholder="How can we assist with your cake order or bakery questions?"
                  value={form.message}
                  onChange={(e) => setForm({ ...form, message: e.target.value })}
                />
                <Button
                  type="submit"
                  size="lg"
                  disabled={isSubmitting}
                  className="w-full font-bold shadow-soft hover:shadow-elevated transition-all active:scale-95"
                >
                  {isSubmitting ? (
                    <span className="inline-flex items-center gap-2">
                      <span className="w-4 h-4 border-2 border-white/30 border-t-white rounded-full animate-spin" />
                      Sending Message...
                    </span>
                  ) : (
                    <span className="inline-flex items-center gap-2">
                      <Send className="w-4 h-4" />
                      Submit Enquiry
                    </span>
                  )}
                </Button>
              </form>
            )}
          </Card>
        </div>
      </main>

      <Footer />
    </div>
  );
}
