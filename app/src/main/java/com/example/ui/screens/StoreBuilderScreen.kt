package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.CartItem
import com.example.data.model.StoreOrder
import com.example.data.model.StoreProduct
import com.example.data.model.StoreProject
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.GlassCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusChip
import com.example.ui.theme.AmberSecondary
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseError

@Composable
fun StoreBuilderScreen(
    stores: List<StoreProject>,
    selectedStoreId: String?,
    products: List<StoreProduct>,
    orders: List<StoreOrder>,
    cart: List<CartItem>,
    onSelectStore: (String) -> Unit,
    onCreateStore: (String, String, String) -> Unit,
    onAddProduct: (String, String, String, Double, Long, String) -> Unit,
    onDeleteProduct: (String) -> Unit,
    onAddToCart: (StoreProduct) -> Unit,
    onRemoveFromCart: (String) -> Unit,
    onCheckoutCart: (String, String, String, Boolean) -> Unit,
    onUpdateOrderStatus: (String, String) -> Unit,
    onConfigureGateway: (String, String, Boolean) -> Unit
) {
    var activeTab by remember { mutableIntStateOf(0) }
    var showNewStoreDialog by remember { mutableStateOf(false) }
    var showNewProductDialog by remember { mutableStateOf(false) }
    var showCheckoutDialog by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf("الكل") }

    val activeStore = stores.firstOrNull { it.id == selectedStoreId } ?: stores.firstOrNull()
    if (activeStore != null && selectedStoreId != activeStore.id) {
        onSelectStore(activeStore.id)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(modifier = Modifier.height(4.dp)) }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionHeader(
                    title = "منصة المتاجر الإلكترونية",
                    subtitle = "المنتجات، التصنيفات، السلة، الطلبات، العملاء وبوابات الدفع.",
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { showNewStoreDialog = true },
                    modifier = Modifier.height(44.dp).testTag("new_store_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("متجر جديد")
                }
            }
        }

        if (activeStore == null) {
            item {
                EmptyStatePanel(
                    icon = Icons.Filled.ShoppingBag,
                    title = "لا توجد متاجر بعد",
                    subtitle = "أنشئ متجراً جديداً أو اطلب من الوكيل الذكي إنشاء متجر متكامل بمنتجاته."
                )
            }
        } else {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    stores.forEach { store ->
                        val isSel = store.id == activeStore.id
                        OutlinedButton(
                            onClick = { onSelectStore(store.id) },
                            border = BorderStroke(1.dp, if (isSel) CyanPrimary else MaterialTheme.colorScheme.outline),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (isSel) CyanPrimary.copy(alpha = 0.16f) else Color.Transparent
                            )
                        ) {
                            Text("${store.name} (${store.currency})")
                        }
                    }
                }
            }

            item {
                val tabs = listOf(
                    "المنتجات (${products.size})",
                    "السلة (${cart.sumOf { it.quantity }})",
                    "الطلبات (${orders.size})",
                    "الدفع الإلكتروني"
                )
                TabRow(selectedTabIndex = activeTab) {
                    tabs.forEachIndexed { idx, label ->
                        Tab(
                            selected = activeTab == idx,
                            onClick = { activeTab = idx },
                            text = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
            }

            when (activeTab) {
                // Tab 0: Products & Categories
                0 -> {
                    val categories = listOf("الكل") + products.map { it.category }.distinct().filter { it.isNotBlank() }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                categories.forEach { cat ->
                                    OutlinedButton(
                                        onClick = { selectedCategory = cat },
                                        border = BorderStroke(1.dp, if (selectedCategory == cat) AmberSecondary else MaterialTheme.colorScheme.outline)
                                    ) {
                                        Text(cat, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = { showNewProductDialog = true }, modifier = Modifier.height(42.dp)) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("منتج")
                            }
                        }
                    }

                    val filtered = if (selectedCategory == "الكل") products else products.filter { it.category == selectedCategory }
                    items(filtered, key = { it.id }) { prod ->
                        GlassCard {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(prod.name, style = MaterialTheme.typography.titleMedium)
                                        Text("${prod.category} • SKU: ${prod.sku}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    StatusChip("${prod.price} ${activeStore.currency}", EmeraldSuccess)
                                }
                                if (prod.description.isNotBlank()) {
                                    Text(prod.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("المخزون: ${prod.stock}", style = MaterialTheme.typography.labelMedium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { onAddToCart(prod) },
                                            modifier = Modifier.height(40.dp)
                                        ) {
                                            Icon(Icons.Filled.AddShoppingCart, contentDescription = "إضافة للسلة", modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("أضف للسلة")
                                        }
                                        IconButton(onClick = { onDeleteProduct(prod.id) }) {
                                            Icon(Icons.Filled.Delete, contentDescription = "حذف المنتج", tint = RoseError)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Tab 1: Shopping Cart
                1 -> {
                    if (cart.isEmpty()) {
                        item {
                            EmptyStatePanel(
                                icon = Icons.Filled.ShoppingCart,
                                title = "السلة فارغة",
                                subtitle = "أضف منتجات من تبويب المنتجات لإتمام الطلب."
                            )
                        }
                    } else {
                        items(cart, key = { it.product.id }) { item ->
                            GlassCard {
                                Row(
                                    modifier = Modifier.padding(14.dp).fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.product.name, style = MaterialTheme.typography.titleSmall)
                                        Text("الكمية: ${item.quantity} × ${item.product.price} ${activeStore.currency}", style = MaterialTheme.typography.bodyMedium)
                                    }
                                    IconButton(onClick = { onRemoveFromCart(item.product.id) }) {
                                        Icon(Icons.Filled.Delete, contentDescription = "إزالة من السلة", tint = RoseError)
                                    }
                                }
                            }
                        }
                        item {
                            val total = cart.sumOf { it.product.price * it.quantity }
                            GlassCard(borderColor = CyanPrimary) {
                                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("الإجمالي: $total ${activeStore.currency}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                    Button(
                                        onClick = { showCheckoutDialog = true },
                                        modifier = Modifier.fillMaxWidth().height(48.dp)
                                    ) {
                                        Text("إتمام الطلب والدفع")
                                    }
                                }
                            }
                        }
                    }
                }

                // Tab 2: Orders & Customers
                2 -> {
                    if (orders.isEmpty()) {
                        item {
                            EmptyStatePanel(
                                icon = Icons.Filled.ShoppingBag,
                                title = "لا توجد طلبات حتى الآن",
                                subtitle = "ستظهر هنا طلبات العملاء وحالة التحقق من الدفع."
                            )
                        }
                    } else {
                        items(orders, key = { it.id }) { ord ->
                            GlassCard {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("${ord.customerName} (${ord.customerPhone})", style = MaterialTheme.typography.titleSmall)
                                        StatusChip(ord.paymentStatus, if (ord.paymentStatus == "VERIFIED") EmeraldSuccess else AmberSecondary)
                                    }
                                    Text(ord.itemsSummary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("المبلغ: ${ord.totalAmount} ${activeStore.currency} • المرجع: ${ord.paymentReference}", style = MaterialTheme.typography.labelMedium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf("PROCESSING" to "تجهيز", "SHIPPED" to "شحن", "DELIVERED" to "تم التسليم").forEach { (st, lbl) ->
                                            OutlinedButton(
                                                onClick = { onUpdateOrderStatus(ord.id, st) },
                                                modifier = Modifier.height(36.dp)
                                            ) {
                                                Text(lbl, style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Tab 3: Payment Gateway Readiness
                3 -> {
                    item {
                        var selectedGw by remember(activeStore.id) { mutableStateOf(activeStore.paymentGateway) }
                        var webhookReady by remember(activeStore.id) { mutableStateOf(activeStore.paymentWebhookConfigured) }
                        GlassCard {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Filled.Payment, contentDescription = null, tint = CyanPrimary)
                                    Text("إعداد بوابة الدفع الإلكتروني", style = MaterialTheme.typography.titleMedium)
                                }
                                Text(
                                    "يدعم النظام Stripe و Moyasar و HyperPay والدفع عند الاستلام، مع اشتراط تحقق Webhook قبل اعتبار الدفع ناجحاً.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    listOf("STRIPE", "MOYASAR", "HYPERPAY", "COD").forEach { gw ->
                                        OutlinedButton(
                                            onClick = { selectedGw = gw },
                                            border = BorderStroke(1.dp, if (selectedGw == gw) CyanPrimary else MaterialTheme.colorScheme.outline)
                                        ) {
                                            Text(gw)
                                        }
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = webhookReady, onCheckedChange = { webhookReady = it })
                                    Text("تفعيل التحقق الصارم عبر Webhook قبل تأكيد الدفع", style = MaterialTheme.typography.bodyMedium)
                                }
                                Button(
                                    onClick = { onConfigureGateway(activeStore.id, selectedGw, webhookReady) },
                                    modifier = Modifier.fillMaxWidth().height(46.dp)
                                ) {
                                    Text("حفظ إعدادات الدفع")
                                }
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }

    if (showNewStoreDialog) {
        var name by remember { mutableStateOf("") }
        var currency by remember { mutableStateOf("SAR") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewStoreDialog = false },
            title = { Text("إنشاء متجر جديد") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("اسم المتجر") })
                    OutlinedTextField(value = currency, onValueChange = { currency = it }, label = { Text("العملة (SAR / USD)") })
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("وصف المتجر") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        onCreateStore(name, currency.ifBlank { "SAR" }, desc)
                        showNewStoreDialog = false
                    }
                }) { Text("إنشاء") }
            },
            dismissButton = { TextButton(onClick = { showNewStoreDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showNewProductDialog) {
        var name by remember { mutableStateOf("") }
        var cat by remember { mutableStateOf("عام") }
        var price by remember { mutableStateOf("99") }
        var stock by remember { mutableStateOf("25") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewProductDialog = false },
            title = { Text("إضافة منتج") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("اسم المنتج") })
                    OutlinedTextField(value = cat, onValueChange = { cat = it }, label = { Text("التصنيف") })
                    OutlinedTextField(value = price, onValueChange = { price = it }, label = { Text("السعر") })
                    OutlinedTextField(value = stock, onValueChange = { stock = it }, label = { Text("المخزون") })
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("الوصف") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        onAddProduct(
                            name, cat, desc,
                            price.toDoubleOrNull() ?: 50.0,
                            stock.toLongOrNull() ?: 10L,
                            "SKU-${System.currentTimeMillis() % 10000}"
                        )
                        showNewProductDialog = false
                    }
                }) { Text("إضافة") }
            },
            dismissButton = { TextButton(onClick = { showNewProductDialog = false }) { Text("إلغاء") } }
        )
    }

    if (showCheckoutDialog) {
        var cName by remember { mutableStateOf("") }
        var cEmail by remember { mutableStateOf("") }
        var cPhone by remember { mutableStateOf("") }
        var isCod by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showCheckoutDialog = false },
            title = { Text("إتمام الطلب") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = cName, onValueChange = { cName = it }, label = { Text("اسم العميل") })
                    OutlinedTextField(value = cEmail, onValueChange = { cEmail = it }, label = { Text("البريد الإلكتروني") })
                    OutlinedTextField(value = cPhone, onValueChange = { cPhone = it }, label = { Text("رقم الجوال") })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = isCod, onCheckedChange = { isCod = it })
                        Text("الدفع عند الاستلام (خلاف ذلك: بانتظار تحقق Webhook)")
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (cName.isNotBlank()) {
                        onCheckoutCart(cName, cEmail, cPhone, isCod)
                        showCheckoutDialog = false
                    }
                }) { Text("تأكيد الطلب") }
            },
            dismissButton = { TextButton(onClick = { showCheckoutDialog = false }) { Text("إلغاء") } }
        )
    }
}
