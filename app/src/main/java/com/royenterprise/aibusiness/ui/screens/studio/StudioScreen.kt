package com.royenterprise.aibusiness.ui.screens.studio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import com.royenterprise.aibusiness.data.local.db.entity.ProductItemEntity

@Composable
fun StudioScreen(viewModel: StudioViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var imageUrl by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Products & AI Studio", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(state.workspace?.let { "Workspace: ${it.name} • Catalog tab: ${it.productCatalogTab}" } ?: "No active workspace", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = viewModel::syncProducts, enabled = !state.isLoading) { Text(if (state.isLoading) "Working..." else "Sync Catalog") }
                OutlinedButton(onClick = { showAdd = !showAdd }) { Text(if (showAdd) "Close" else "Add Product") }
            }
        }
        if (showAdd) {
            item {
                Card {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(name, { name = it }, label = { Text("Product name") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(price, { price = it }, label = { Text("Price") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(desc, { desc = it }, label = { Text("Description") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(imageUrl, { imageUrl = it }, label = { Text("Reference image URL / Drive link") }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            viewModel.addManualProduct(name, price, desc, imageUrl)
                            name = ""; price = ""; desc = ""; imageUrl = ""; showAdd = false
                        }) { Text("Save Product") }
                    }
                }
            }
        }

        if (state.message.isNotBlank()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text(state.message, modifier = Modifier.padding(12.dp))
                }
            }
        }

        item { Text("Product Catalog", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
        if (state.products.isEmpty()) {
            item { Text("No products yet. Sync the Product Catalog tab or add one manually.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            items(state.products, key = { it.id }) { product ->
                ProductRow(product = product, selected = state.selectedProduct?.id == product.id, onClick = { viewModel.selectProduct(product) })
            }
        }

        item {
            val product = state.selectedProduct
            if (product != null) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("AI Content Studio", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("${product.productName} • ৳${formatAmount(product.price)} • ${product.stockStatus}")
                        if (product.referenceImageUrl.isNotBlank()) {
                            AsyncImage(
                                model = product.referenceImageUrl,
                                contentDescription = "Reference image",
                                modifier = Modifier.fillMaxWidth().height(180.dp),
                                contentScale = ContentScale.Crop
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = viewModel::generateCaptionAndScript, enabled = !state.isLoading) { Text("Caption/Script") }
                            OutlinedButton(onClick = viewModel::generatePromoImage, enabled = !state.isLoading) { Text("Promo Image") }
                        }
                        OutlinedButton(onClick = viewModel::generateVoiceover, enabled = !state.isLoading) { Text("Generate Voiceover (ElevenLabs)") }

                        if (state.generatedCaption.isNotBlank()) {
                            Text("Generated Content", fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(
                                value = state.generatedCaption,
                                onValueChange = {},
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 5,
                                readOnly = true
                            )
                        }
                        if (state.generatedImagePath.isNotBlank()) {
                            Text("Generated image path:", style = MaterialTheme.typography.labelLarge)
                            Text(state.generatedImagePath, style = MaterialTheme.typography.bodySmall)
                        }
                        if (state.generatedVoicePath.isNotBlank()) {
                            Text("Generated voice path:", style = MaterialTheme.typography.labelLarge)
                            Text(state.generatedVoicePath, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Queue to channel (Quality Gate applied automatically)", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { viewModel.queueGeneratedPost("WHATSAPP_STATUS") }) { Text("WA Status") }
                            OutlinedButton(onClick = { viewModel.queueGeneratedPost("FACEBOOK_PAGE") }) { Text("Facebook") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { viewModel.queueGeneratedPost("INSTAGRAM") }) { Text("Instagram") }
                            OutlinedButton(onClick = { viewModel.queueGeneratedPost("YOUTUBE") }) { Text("YouTube") }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun ProductRow(product: ProductItemEntity, selected: Boolean, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (product.referenceImageUrl.isNotBlank()) {
                AsyncImage(model = product.referenceImageUrl, contentDescription = product.productName, modifier = Modifier.size(64.dp), contentScale = ContentScale.Crop)
            }
            Column(Modifier.weight(1f)) {
                Text(product.productName, fontWeight = FontWeight.SemiBold)
                Text("${product.category} • ৳${formatAmount(product.price)}", style = MaterialTheme.typography.bodySmall)
                Text(product.stockStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

private fun formatAmount(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else String.format("%.2f", value)
