/** Files are named after StuvvionBrandAssets (sharedLogic); `_dark` is the inverted variant. */
export default function AppLogo() {
    return (
        <>
            <img src="/brand/stuvvion_logo.svg" alt="Stuvvion" className="size-60 shrink-0 dark:hidden" />
            <img src="/brand/stuvvion_logo_dark.svg" alt="Stuvvion" className="hidden size-60 shrink-0 dark:block" />
            {/*{!compact && (*/}
            {/*    <div className="ml-1 grid flex-1 text-left leading-tight">*/}
            {/*        <span className="truncate text-xs text-muted-foreground">Manager</span>*/}
            {/*    </div>*/}
            {/*)}*/}
        </>
    );
}
