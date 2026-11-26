package com.junzhou.service;

import com.junzhou.entity.AddressBook;
import java.util.List;

public interface AddressBookService {

    /** 查询当前用户的地址列表。 */
    List<AddressBook> list(AddressBook addressBook);

    /** 为当前用户保存新地址。 */
    void save(AddressBook addressBook);

    /** 读取当前用户有权访问的指定地址。 */
    AddressBook getById(Long id);

    /** 更新当前用户的指定地址。 */
    void update(AddressBook addressBook);

    /** 将指定地址设为当前用户的默认地址。 */
    void setDefault(AddressBook addressBook);

    /** 删除当前用户的指定地址。 */
    void deleteById(Long id);

}
