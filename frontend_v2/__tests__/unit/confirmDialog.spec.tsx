import React from 'react';
import { describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ConfirmDialog } from '@/components/ui/ConfirmDialog';

describe('components/ui/ConfirmDialog (Test B: Real React component)', () => {
  it('renders title, description, and action buttons when open, and invokes callbacks on click', async () => {
    const user = userEvent.setup();
    const onClose = vi.fn();
    const onConfirm = vi.fn().mockResolvedValue(undefined);

    render(
      <ConfirmDialog
        isOpen={true}
        onClose={onClose}
        onConfirm={onConfirm}
        title="Approve Refund"
        description="Are you sure you want to approve this refund request?"
        confirmLabel="Approve"
        cancelLabel="Back"
      />
    );

    expect(screen.getByText('Approve Refund')).toBeInTheDocument();
    expect(
      screen.getByText('Are you sure you want to approve this refund request?')
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Back' }));
    expect(onClose).toHaveBeenCalledTimes(1);

    await user.click(screen.getByRole('button', { name: 'Approve' }));
    expect(onConfirm).toHaveBeenCalledTimes(1);
  });

  it('does not render dialog content when isOpen is false', () => {
    render(
      <ConfirmDialog
        isOpen={false}
        onClose={vi.fn()}
        onConfirm={vi.fn()}
        title="Hidden Dialog"
        description="Should not be visible"
      />
    );

    expect(screen.queryByText('Hidden Dialog')).not.toBeInTheDocument();
  });
});
