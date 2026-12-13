import { Button } from '@/components/ui/button';

export function Pager({ offset, total, limit, onOffset }: { offset: number; total: number; limit: number; onOffset: (o: number) => void }) {
    return (
        <div className="flex justify-end gap-2">
            <Button variant="outline" size="sm" disabled={offset === 0} onClick={() => onOffset(Math.max(0, offset - limit))}>Anterior</Button>
            <Button variant="outline" size="sm" disabled={offset + limit >= total} onClick={() => onOffset(offset + limit)}>Siguiente</Button>
        </div>
    );
}
