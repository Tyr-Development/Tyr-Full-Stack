package io.github.heatwaveqc.tyr.fullstack.production;

import java.util.Objects;
import java.util.function.BooleanSupplier;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import static io.github.heatwaveqc.tyr.fullstack.production.PaymentExecutor.Source;

/**
 * Typed native payment adapters. Resolve fresh authorized loaded handles by stable backing
 * identity before use. This class does not discover neighbors, infer permissions or convert currencies.
 */
public final class NativePaymentSources {
    private NativePaymentSources() {}

    public static Source energy(IEnergyStorage storage, BooleanSupplier live) {
        Objects.requireNonNull(storage);
        Objects.requireNonNull(live);
        return new Source() {
            private long transfer(long requested, boolean simulate) {
                int amount = nativeAmount(requested);
                if (!live.getAsBoolean() || !storage.canExtract() || !live.getAsBoolean()) return 0;
                return checked(storage.extractEnergy(amount, simulate), amount);
            }
            @Override public long available(long requested) { return transfer(requested,true); }
            @Override public long debit(long requested) { return transfer(requested,false); }
        };
    }

    public static Source fluid(IFluidHandler handler, FluidStack fluid, BooleanSupplier live) {
        Objects.requireNonNull(handler);
        Objects.requireNonNull(fluid);
        Objects.requireNonNull(live);
        if (fluid.isEmpty()) throw new IllegalArgumentException("Missing fluid identity");
        var identity = fluid.copyWithAmount(1);
        return new Source() {
            private long transfer(long requested, IFluidHandler.FluidAction action) {
                int amount = nativeAmount(requested);
                if (!live.getAsBoolean()) return 0;
                var response = handler.drain(identity.copyWithAmount(amount), action);
                if (response.isEmpty()) return 0;
                if (!FluidStack.isSameFluidSameComponents(identity, response))
                    throw new IllegalStateException("Wrong fluid returned by native provider");
                return checked(response.getAmount(),amount);
            }
            @Override public long available(long requested) {
                return transfer(requested,IFluidHandler.FluidAction.SIMULATE);
            }
            @Override public long debit(long requested) {
                return transfer(requested,IFluidHandler.FluidAction.EXECUTE);
            }
        };
    }

    /** Reuse typed fluid payment for a verified local single tank. Confirm the real balance
     * delta as well as the native drain receipt; never call execute for a known short quote.
     */
    static Source localFluid(IFluidHandler handler,FluidStack fluid,BooleanSupplier live) {
        var identity=fluid.copyWithAmount(1);
        var delegate=fluid(handler,identity,live);
        java.util.function.IntSupplier balance=()->{
            if(handler.getTanks()!=1) throw new IllegalStateException("Local tank shape changed");
            var held=handler.getFluidInTank(0);
            if(held.isEmpty()) return 0;
            if(!FluidStack.isSameFluidSameComponents(identity,held))
                throw new IllegalStateException("Local tank fluid identity changed");
            return held.getAmount();
        };
        return new Source() {
            public long available(long requested) {
                int amount=nativeAmount(requested);
                if(!live.getAsBoolean()) return 0;
                int before=balance.getAsInt();
                if(!live.getAsBoolean() || before==0) return 0;
                long quote=delegate.available(Math.min(amount,before));
                if(!live.getAsBoolean()) return 0;
                if(balance.getAsInt()!=before) throw new IllegalStateException("Fluid simulation mutated storage");
                return live.getAsBoolean()?quote:0;
            }
            public long debit(long requested) {
                int amount=nativeAmount(requested);
                if(available(amount)!=amount || !live.getAsBoolean()) return 0;
                int before=balance.getAsInt();
                if(before<amount || !live.getAsBoolean()) return 0;
                long receipt=delegate.debit(amount);
                if((long)before-balance.getAsInt()!=receipt)
                    throw new IllegalStateException("Fluid debit receipt disagrees with measured balance");
                return receipt;
            }
        };
    }

    /** Exact integer store without a native simulated withdrawal method.
     * The withdrawal callback receives the observed balance and the full requested debit.
     * Insufficient balance never invokes a partial setter; the actual change is measured.
     */
    static Source measuredInteger(java.util.function.IntSupplier balance,
            java.util.function.BiConsumer<Integer,Integer> withdraw,BooleanSupplier live) {
        Objects.requireNonNull(balance); Objects.requireNonNull(withdraw); Objects.requireNonNull(live);
        return new Source() {
            public long available(long requested) {
                int n=nativeAmount(requested);
                if(!live.getAsBoolean()) return 0;
                int before=balance.getAsInt();
                if(before<0) throw new IllegalStateException("Negative native balance");
                return live.getAsBoolean()?Math.min(n,before):0;
            }
            public long debit(long requested) {
                int n=nativeAmount(requested);
                if(!live.getAsBoolean()) return 0;
                int before=balance.getAsInt();
                if(before<0) throw new IllegalStateException("Negative native balance");
                if(before<n || !live.getAsBoolean()) return 0;
                withdraw.accept(before,n);
                int after=balance.getAsInt();
                if(after<0 || after>before) throw new IllegalStateException("Invalid native balance after debit");
                return checked(before-after,n);
            }
        };
    }

    private static int nativeAmount(long requested) {
        if (requested <= 0 || requested > Integer.MAX_VALUE)
            throw new IllegalArgumentException("Unsupported native debit amount");
        return (int) requested;
    }

    private static long checked(int measured, int maximum) {
        if (measured < 0 || measured > maximum)
            throw new IllegalStateException("Invalid native debit receipt");
        return measured;
    }
}
