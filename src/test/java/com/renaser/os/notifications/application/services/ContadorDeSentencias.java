package com.renaser.os.notifications.application.services;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;

/**
 * Cuenta las sentencias SQL que manda a la base el hilo de la prueba mientras corre una acción ({@link #contar}). Envuelve el {@link DataSource}
 * del contexto a nivel JDBC, así que ve JPA, {@code JdbcTemplate} y {@code JdbcClient} por igual (las estadísticas de Hibernate no ven los dos
 * últimos). Solo cuenta el hilo que llamó a {@link #contar}: las tareas programadas del contexto no se mezclan.
 *
 * <p>Misma técnica que {@code MedidorDeConsultas} de {@code /home}; aparte porque aquel es de su paquete.
 */
@TestConfiguration(proxyBeanMethods = false)
class ContadorDeSentencias {

    private static final ThreadLocal<long[]> CUENTA = new ThreadLocal<>();
    private static final Set<String> EJECUTORES = Set.of("execute", "executeQuery", "executeUpdate",
            "executeLargeUpdate", "executeBatch", "executeLargeBatch");

    /** Cuántas sentencias mandó a la base este hilo mientras corría {@code accion}. */
    static long contar(Runnable accion) {
        long[] cuenta = {0};
        CUENTA.set(cuenta);
        try {
            accion.run();
        } finally {
            CUENTA.remove();
        }
        return cuenta[0];
    }

    @Bean
    static BeanPostProcessor contadorDeSentencias() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String nombre) {
                if (bean instanceof DataSource base && !(bean instanceof DataSourceContado)) {
                    return new DataSourceContado(base);
                }
                return bean;
            }
        };
    }

    private static final class DataSourceContado extends DelegatingDataSource {

        DataSourceContado(DataSource destino) {
            super(destino);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return contada(super.getConnection());
        }

        @Override
        public Connection getConnection(String usuario, String clave) throws SQLException {
            return contada(super.getConnection(usuario, clave));
        }
    }

    private static Connection contada(Connection real) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, metodo, argumentos) -> {
                    Object resultado = invocar(real, metodo, argumentos);
                    String nombre = metodo.getName();
                    if (nombre.equals("prepareStatement") || nombre.equals("prepareCall")) {
                        return sentenciaContada((PreparedStatement) resultado, PreparedStatement.class);
                    }
                    return nombre.equals("createStatement") ? sentenciaContada((Statement) resultado, Statement.class) : resultado;
                });
    }

    private static Object sentenciaContada(Statement real, Class<?> tipo) {
        return Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (proxy, metodo, argumentos) -> {
            long[] cuenta = CUENTA.get();
            if (cuenta != null && EJECUTORES.contains(metodo.getName())) {
                cuenta[0]++;
            }
            return invocar(real, metodo, argumentos);
        });
    }

    private static Object invocar(Object destino, Method metodo, Object[] argumentos) throws Throwable {
        try {
            return metodo.invoke(destino, argumentos);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
