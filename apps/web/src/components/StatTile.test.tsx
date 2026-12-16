import { describe, it, expect } from 'vitest';
import { render, screen } from '@testing-library/react';
import { StatTile } from './StatTile';

describe('StatTile', () => {
  it('라벨·값·보조값을 보이고 어조를 토큰 클래스로 칠한다', () => {
    render(<StatTile label="현재 김프" value="+1.23%" sub="12:00:05 KST" tone="up" />);

    expect(screen.getByText('현재 김프')).toBeInTheDocument();
    expect(screen.getByText('12:00:05 KST')).toBeInTheDocument();

    const value = screen.getByText('+1.23%');
    expect(value).toHaveClass('text-up', 'tabular-nums');
  });

  it('하락 어조는 text-down 이다', () => {
    render(<StatTile label="김프" value="-0.40%" tone="down" />);

    expect(screen.getByText('-0.40%')).toHaveClass('text-down');
  });
});
