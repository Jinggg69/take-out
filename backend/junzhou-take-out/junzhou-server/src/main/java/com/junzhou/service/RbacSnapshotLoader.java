package com.junzhou.service;

import com.junzhou.security.*;
import org.springframework.transaction.annotation.*;
import java.util.*;

public interface RbacSnapshotLoader {
    /** 在同一读事务中构建指定员工的门店与权限快照。 */
    AuthorizationSnapshot load(Long tenant,Long employee);
}
