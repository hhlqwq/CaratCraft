package com.platform.config;

import com.platform.modules.sys.service.ServiceSettings.RuntimeSettings;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.function.Function;
import java.util.function.Supplier;

/** 保留现有 SDK 注入接口, 每次调用选择完整的已生效快照. */
final class VersionedChannelClient<T> {
    private long revision = -1;
    private T client;

    /** 比较运行版本, 同一套凭据复用 SDK 和连接资源. */
    synchronized T resolve(RuntimeSettings settings, Function<RuntimeSettings, T> factory) {
        if (settings.revision() != revision) {
            client = factory.apply(settings);
            revision = settings.revision();
        }
        return client;
    }

    /** 给现有众多服务提供 SDK 接口, 调试名称不输出 SDK 属性. */
    static <T> T delegate(Class<T> type, Supplier<T> client) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, operation, arguments) -> {
                    if (operation.getDeclaringClass() == Object.class) {
                        return switch (operation.getName()) {
                            case "equals" -> proxy == arguments[0];
                            case "hashCode" -> System.identityHashCode(proxy);
                            default -> type.getSimpleName() + "VersionedClient";
                        };
                    }
                    try {
                        return operation.invoke(client.get(), arguments);
                    } catch (InvocationTargetException error) {
                        throw error.getCause();
                    }
                }));
    }
}
