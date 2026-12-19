package com.tsuk1.itsmygo.common.util;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 事务回调工具：把「提交后执行 / 回滚后执行」的样板代码收成一行。
 *
 * <p>为什么需要它：方法正常返回后，Spring 在代理层提交事务时仍可能失败，
 * 这种异常不会进入业务代码里的 try/catch。所以「通知商家 / 退令牌 / 退库存」
 * 这类必须跟着事务结果走的动作，要挂在事务同步回调上。</p>
 */
public final class TransactionCallbacks {

    private TransactionCallbacks() {
    }

    /** 事务提交后执行；当前没有事务时立即执行 */
    public static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    /** 事务回滚后执行；当前没有事务时不执行（没有事务就谈不上回滚） */
    public static void afterRollback(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != TransactionSynchronization.STATUS_COMMITTED) {
                        action.run();
                    }
                }
            });
        }
    }
}
