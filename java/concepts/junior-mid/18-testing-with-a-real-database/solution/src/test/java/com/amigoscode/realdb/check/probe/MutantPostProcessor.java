package com.amigoscode.realdb.check.probe;

import com.amigoscode.realdb.catalogue.Book;
import com.amigoscode.realdb.catalogue.BookRepository;
import com.amigoscode.realdb.subscription.SubscriberRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.TypedQuery;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ClassUtils;

/**
 * Wraps BookRepository and SubscriberRepository in every Spring context your tests start. While no
 * {@link Mutant} is switched on, every call goes straight through to the real repository. While one is
 * on, the one method it names runs the query from start/ instead.
 */
final class MutantPostProcessor implements BeanPostProcessor {

    private final ConfigurableListableBeanFactory beanFactory;

    MutantPostProcessor(ConfigurableListableBeanFactory beanFactory) {
        this.beanFactory = beanFactory;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof BookRepository || bean instanceof SubscriberRepository) {
            return Proxy.newProxyInstance(bean.getClass().getClassLoader(),
                    ClassUtils.getAllInterfaces(bean), (proxy, method, args) -> invoke(bean, method, args));
        }
        return bean;
    }

    private Object invoke(Object repository, Method method, Object[] args) throws Throwable {
        Mutant mutant = Mutant.active();
        if (mutant == Mutant.TOP_RATED && method.getName().equals("findTopRated") && repository instanceof BookRepository) {
            TypedQuery<Book> query = entityManager().createQuery("select b from Book b order by b.rating desc", Book.class);
            if (args != null && args.length == 1 && args[0] instanceof Limit limit && limit.isLimited()) {
                query.setMaxResults(limit.max());
            }
            return query.getResultList();
        }
        if (mutant == Mutant.SHELF_ORDER && method.getName().equals("findByShelf") && repository instanceof BookRepository) {
            return entityManager().createQuery("select b from Book b where b.shelf = :shelf", Book.class)
                    .setParameter("shelf", args[0])
                    .getResultList();
        }
        if (mutant == Mutant.ON_CONFLICT && method.getName().equals("subscribe") && repository instanceof SubscriberRepository) {
            TransactionTemplate transaction = new TransactionTemplate(beanFactory.getBean(PlatformTransactionManager.class));
            JdbcTemplate jdbc = new JdbcTemplate(beanFactory.getBean(DataSource.class));
            Integer rows = transaction.execute(status -> jdbc.update(
                    "insert into subscriber (email) values (?) on conflict (email) do nothing", args[0]));
            return rows;
        }
        try {
            return method.invoke(repository, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private EntityManager entityManager() {
        return SharedEntityManagerCreator.createSharedEntityManager(beanFactory.getBean(EntityManagerFactory.class));
    }
}
