import { describe, it, expect } from 'vitest';
import { render, screen } from '@testing-library/react';
import { StatTile } from './StatTile';

describe('StatTile', () => {
  it('라벨·값·보조값·상태 문구를 보이고 어조·상태를 토큰 클래스로 칠한다', () => {
    render(
      <StatTile
        label="현재 김프"
        value="+1.23%"
        sub="12:00:05 KST"
        tone="up"
        status={{ kind: 'warn', label: '지연' }}
      />,
    );

    expect(screen.getByText('현재 김프')).toBeInTheDocument();
    expect(screen.getByText('12:00:05 KST')).toBeInTheDocument();
    expect(screen.getByText('지연')).toBeInTheDocument();

    const value = screen.getByText('+1.23%');
    expect(value).toHaveClass('text-up', 'tabular-nums');

    const dot = screen.getByTestId('stat-tile-status-dot');
    expect(dot).toHaveClass('bg-status-warn');
  });

  it('하락 어조는 text-down 이고 상태가 없으면 점도 없다', () => {
    render(<StatTile label="김프" value="-0.40%" tone="down" />);

    expect(screen.getByText('-0.40%')).toHaveClass('text-down');
    expect(screen.queryByTestId('stat-tile-status-dot')).toBeNull();
  });

  it('href 를 주면 링크로 렌더한다', () => {
    render(<StatTile label="박스 위치" value="약 P38" href="/box" />);

    expect(screen.getByRole('link')).toHaveAttribute('href', '/box');
  });
});
