import * as React from 'react';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { cn } from '@/lib/utils';

/**
 * shadcn (Radix) Select with the familiar `<option>` children API, so every picker in the app is the same accessible
 * component. Radix forbids an empty item value, so the empty option is mapped to a sentinel and reported back as ''.
 * `onChange` receives `{ target: { value } }` like a native select.
 */
const EMPTY = '__empty__';
type Opt = { value: string; label: React.ReactNode; disabled?: boolean };

function collect(children: React.ReactNode): Opt[] {
    const out: Opt[] = [];
    React.Children.forEach(children, (c) => {
        if (!React.isValidElement(c)) return;
        const el = c as React.ReactElement<{ value?: string | number; children?: React.ReactNode; disabled?: boolean }>;
        if (el.type === React.Fragment) { out.push(...collect(el.props.children)); return; }
        if (el.type === 'option') out.push({ value: String(el.props.value ?? ''), label: el.props.children, disabled: el.props.disabled });
    });
    return out;
}

type Props = Omit<React.ComponentProps<'select'>, 'onChange' | 'value'> & {
    value?: string;
    onChange?: (e: { target: { value: string } }) => void;
};

export const NativeSelect = React.forwardRef<HTMLButtonElement, Props>(({ className, children, value = '', onChange, disabled, ...rest }, ref) => {
    const options = collect(children);
    const placeholder = options.find((o) => o.value === '');
    const current = options.find((o) => o.value === value);
    return (
        <Select value={value === '' ? EMPTY : value} onValueChange={(v) => onChange?.({ target: { value: v === EMPTY ? '' : v } })} disabled={disabled}>
            <SelectTrigger ref={ref} className={cn('w-full', className)} aria-label={rest['aria-label']} data-placeholder={value === '' ? '' : undefined}>
                <SelectValue>{current ? current.label : placeholder?.label}</SelectValue>
            </SelectTrigger>
            <SelectContent className="max-h-72">
                {options.map((o) => <SelectItem key={o.value || EMPTY} value={o.value === '' ? EMPTY : o.value} disabled={o.disabled}>{o.label}</SelectItem>)}
            </SelectContent>
        </Select>
    );
});
NativeSelect.displayName = 'NativeSelect';
