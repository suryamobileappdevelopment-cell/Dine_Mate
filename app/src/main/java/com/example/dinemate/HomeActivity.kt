package com.example.dinemate

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.dinemate.ui.theme.DineMateTheme
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

data class Restaurant(
    val id: String = "",
    val name: String = "",
    val cuisine: String = "",
    val rating: Double = 0.0,
    val address: String = ""
)

class HomeActivity : ComponentActivity() {

    private val auth: FirebaseAuth by lazy { FirebaseAuth.getInstance() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (auth.currentUser == null) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        setContent {
            DineMateTheme {
                HomeScreen(
                    onLogout = {
                        auth.signOut()
                        startActivity(Intent(this, LoginActivity::class.java))
                        finish()
                    }
                )
            }
        }
    }
}

@Composable
fun HomeScreen(onLogout: () -> Unit) {
    val context = LocalContext.current
    val db = remember { FirebaseFirestore.getInstance() }
    val auth = remember { FirebaseAuth.getInstance() }
    val uid = auth.currentUser?.uid ?: ""

    var searchText by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val restaurants = remember { mutableStateListOf<Restaurant>() }
    val favorites = remember { mutableStateListOf<String>() } // store restaurantIds saved

    // -----------------------------
    // CAMERA (permission + preview)
    // -----------------------------
    var capturedBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        if (bitmap != null) capturedBitmap = bitmap
        else Toast.makeText(context, "Camera cancelled", Toast.LENGTH_SHORT).show()
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            takePictureLauncher.launch(null)
        } else {
            Toast.makeText(context, "Camera permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    fun openCamera() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        if (granted) {
            takePictureLauncher.launch(null)
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // ---------------------------------------
    // 1) Inject sample restaurants ONE TIME
    // ---------------------------------------
    LaunchedEffect(Unit) {
        db.collection("restaurants")
            .limit(1)
            .get()
            .addOnSuccessListener { snap ->
                if (snap.isEmpty) {
                    val sampleList = listOf(
                        hashMapOf("name" to "Brown Sugar Bistro", "cuisine" to "Cafe", "rating" to 4.6, "address" to "City Centre"),
                        hashMapOf("name" to "Spice Route", "cuisine" to "Indian", "rating" to 4.4, "address" to "Linthorpe Road"),
                        hashMapOf("name" to "Sushi Corner", "cuisine" to "Japanese", "rating" to 4.7, "address" to "High Street"),
                        hashMapOf("name" to "Pizza Palace", "cuisine" to "Italian", "rating" to 4.2, "address" to "Baker Street"),
                        hashMapOf("name" to "Grill House", "cuisine" to "BBQ", "rating" to 4.5, "address" to "Town Centre")
                    )
                    sampleList.forEach { item -> db.collection("restaurants").add(item) }
                    Toast.makeText(context, "Sample restaurants added!", Toast.LENGTH_SHORT).show()
                }
            }
    }

    // ---------------------------------------
    // 2) Listen restaurants (realtime)
    // ---------------------------------------
    DisposableEffect(Unit) {
        val reg: ListenerRegistration = db.collection("restaurants")
            .addSnapshotListener { snapshot, e ->
                if (e != null) {
                    isLoading = false
                    errorText = e.message ?: "Something went wrong."
                    return@addSnapshotListener
                }

                restaurants.clear()
                snapshot?.documents?.forEach { doc ->
                    restaurants.add(
                        Restaurant(
                            id = doc.id,
                            name = doc.getString("name") ?: "",
                            cuisine = doc.getString("cuisine") ?: "",
                            rating = doc.getDouble("rating") ?: 0.0,
                            address = doc.getString("address") ?: ""
                        )
                    )
                }

                isLoading = false
                errorText = null
            }

        onDispose { reg.remove() }
    }

    // ---------------------------------------
    // 3) Listen favorites (realtime)
    // users/{uid}/favorites/{restaurantId}
    // ---------------------------------------
    DisposableEffect(uid) {
        if (uid.isBlank()) onDispose { }

        val regFav = db.collection("users")
            .document(uid)
            .collection("favorites")
            .addSnapshotListener { snapshot, e ->
                if (e != null) return@addSnapshotListener
                favorites.clear()
                snapshot?.documents?.forEach { doc -> favorites.add(doc.id) }
            }

        onDispose { regFav.remove() }
    }

    val filtered = remember(restaurants, searchText) {
        val q = searchText.trim().lowercase()
        if (q.isBlank()) restaurants.toList()
        else restaurants.filter {
            it.name.lowercase().contains(q) || it.cuisine.lowercase().contains(q)
        }
    }

    fun toggleFavorite(r: Restaurant) {
        if (uid.isBlank()) return

        val favRef = db.collection("users").document(uid).collection("favorites").document(r.id)

        val isFav = favorites.contains(r.id)
        if (isFav) {
            favRef.delete()
                .addOnSuccessListener { Toast.makeText(context, "Removed from Saved", Toast.LENGTH_SHORT).show() }
                .addOnFailureListener { Toast.makeText(context, "Failed to remove", Toast.LENGTH_SHORT).show() }
        } else {
            val data = hashMapOf(
                "name" to r.name,
                "cuisine" to r.cuisine,
                "rating" to r.rating,
                "address" to r.address
            )
            favRef.set(data)
                .addOnSuccessListener { Toast.makeText(context, "Saved for later", Toast.LENGTH_SHORT).show() }
                .addOnFailureListener { Toast.makeText(context, "Failed to save", Toast.LENGTH_SHORT).show() }
        }
    }

    // -----------------------------
    // UI
    // -----------------------------
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFFF5DEB3),
                        Color(0xFFDEB887),
                        Color(0xFFD2B48C)
                    )
                )
            )
            .statusBarsPadding()
            .padding(16.dp)
    ) {

        // Top bar with Camera + Logout
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "DineMate",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF4E342E)
                )
                Text(
                    text = "Nearby Restaurants",
                    fontSize = 14.sp,
                    color = Color(0xFF5D4037)
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { openCamera() }) {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = "Camera",
                        tint = Color(0xFF4E342E)
                    )
                }
                TextButton(onClick = onLogout) {
                    Text("Logout", color = Color(0xFF4E342E), fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = searchText,
            onValueChange = { searchText = it },
            label = { Text("Search by name or cuisine") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Spacer(Modifier.height(12.dp))

        when {
            isLoading -> {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                }
            }

            errorText != null -> {
                Text(
                    text = errorText ?: "",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            filtered.isEmpty() -> {
                Text(text = "No restaurants found.", color = Color(0xFF5D4037))
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(filtered) { r ->
                        val isFav = favorites.contains(r.id)
                        RestaurantCard(
                            r = r,
                            isFavorite = isFav,
                            onClick = { toggleFavorite(r) }
                        )
                    }
                }
            }
        }
    }

    // Camera preview dialog
    if (capturedBitmap != null) {
        AlertDialog(
            onDismissRequest = { capturedBitmap = null },
            title = { Text("Camera Preview") },
            text = {
                Image(
                    bitmap = capturedBitmap!!.asImageBitmap(),
                    contentDescription = "Captured image",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp)
                )
            },
            confirmButton = {
                TextButton(onClick = { capturedBitmap = null }) { Text("Close") }
            }
        )
    }
}

@Composable
fun RestaurantCard(
    r: Restaurant,
    isFavorite: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }, // ✅ tap card to save/remove
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = r.name.ifBlank { "Unnamed Restaurant" },
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF4E342E)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${r.cuisine.ifBlank { "Cuisine" }} • ⭐ ${String.format("%.1f", r.rating)}",
                    color = Color(0xFF5D4037),
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = r.address.ifBlank { "Address not available" },
                    color = Color(0xFF5D4037),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Icon(
                imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                contentDescription = "Save",
                tint = if (isFavorite) Color(0xFF8D2A2A) else Color(0xFF4E342E),
                modifier = Modifier.size(26.dp)
            )
        }
    }
}
