package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.SettingsEntity
import com.example.l10n.LocalStrings

@Composable
fun OnboardingScreen(
    settings: SettingsEntity,
    onLanguageChange: (String) -> Unit,
    onComplete: (shopName: String, phone: String, address: String, lang: String) -> Unit
) {
    val s = LocalStrings.current
    var shopName by remember(settings.shopName) { mutableStateOf(settings.shopName) }
    var phone by remember(settings.shopPhone) { mutableStateOf(settings.shopPhone) }
    var address by remember(settings.shopAddress) { mutableStateOf(settings.shopAddress) }

    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_onboarding_shop_1798293741214)
    } else null

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top language switcher
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Outlined.Storefront, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        s.appName,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = settings.language == "en",
                        onClick = { onLanguageChange("en") },
                        label = { Text("EN") },
                        modifier = Modifier.testTag("onboard_lang_en")
                    )
                    FilterChip(
                        selected = settings.language == "bn",
                        onClick = { onLanguageChange("bn") },
                        label = { Text("বাংলা") },
                        modifier = Modifier.testTag("onboard_lang_bn")
                    )
                }
            }

            // Hero illustration
            AsyncImage(
                model = R.drawable.img_onboarding_shop_1798293741214,
                contentDescription = s.welcomeTitle,
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(22.dp))
            )

            Text(
                text = s.welcomeTitle,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = s.welcomeSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = shopName,
                onValueChange = { shopName = it },
                label = { Text(s.shopName) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("onboard_shop_name")
            )
            OutlinedTextField(
                value = phone,
                onValueChange = { phone = it },
                label = { Text(s.phone) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = address,
                onValueChange = { address = it },
                label = { Text(s.address) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = s.localStagingNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Button(
                onClick = { onComplete(shopName, phone, address, settings.language) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("onboarding_get_started"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(s.getStarted, style = MaterialTheme.typography.titleMedium)
            }
            TextButton(
                onClick = { onComplete(shopName, phone, address, settings.language) },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text(s.skipForNow)
            }
        }
    }
}
