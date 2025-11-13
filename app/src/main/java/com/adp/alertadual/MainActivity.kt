package com.adp.alertadual

import android.Manifest
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.adp.alertadual.databinding.ActivityMainBinding
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {

    // ViewBinding
    private lateinit var binding: ActivityMainBinding

    // Gestión del Sensor
    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null

    // Umbral de impacto para detectar una caída (fuerza G en m/s^2)
    private val IMPACT_THRESHOLD = 25.0f // ~2.5G

    // Cooldown para evitar múltiples alertas seguidas
    private val COOLDOWN_MS = 5000L // 5 segundos
    private var lastEventTime = 0L

    // Estado de la App
    private var isActivated = false
    private var callNumber: String? = null


    // 1. INICIALIZACIÓN Y GESTIÓN DE PERMISOS
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configurar ViewBinding
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Inicializar el SensorManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        if (accelerometer == null) {
            // El dispositivo no tiene acelerómetro
            binding.textStatus.text = "Error: Acelerómetro no disponible"
            binding.buttonActivate.isEnabled = false
            Toast.makeText(this, "No se encontró acelerómetro", Toast.LENGTH_SHORT).show()
        }

        // Estado inicial del texto de status
        updateStatusUI(false)

        // Configurar el botón principal
        binding.buttonActivate.setOnClickListener {
            if (isActivated) {
                desactivateService()
            } else {
                activateService()
            }
        }
    }

    // Launcher para pedir el permiso de llamada
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                // Si tenemos permiso, procedemos a registrar el sensor y activar
                Log.d("AlertaDual", "Permiso de llamada concedido.")
                registerSensorAndActivate()
            } else {
                // Si no, informamos al usuario.
                Log.w("AlertaDual", "Permiso de llamada denegado.")
                Toast.makeText(this, "Se requiere el permiso de llamada para activar", Toast.LENGTH_LONG).show()
            }
        }


    // 2. LÓGICA DE ACTIVACIÓN / DESACTIVACIÓN
    /**
     * Se llama al pulsar "Activar". Valida el número y pide permiso.
     */
    private fun activateService() {
        // 1. Leer el número de la interfaz
        callNumber = binding.editTextCallNumber.text.toString()

        // 2. Validar que no esté vacío
        if (callNumber.isNullOrBlank()) {
            Toast.makeText(this, "Por favor, introduce un número de teléfono", Toast.LENGTH_SHORT).show()
            return
        }

        // 3. Pedir permiso de llamada. La lógica sigue en el callback del 'permissionLauncher'
        permissionLauncher.launch(Manifest.permission.CALL_PHONE)
    }

    /**
     * Se llama SOLO DESPUÉS de que el permiso sea concedido.
     */
    private fun registerSensorAndActivate() {
        // Registrar el listener del sensor
        sensorManager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI)

        // Actualizar estado y UI
        isActivated = true
        updateStatusUI(true)
        binding.buttonActivate.text = "Desactivar Alertas"

        // Bloquear el campo de texto
        binding.editTextCallNumber.isEnabled = false
    }

    /**
     * Se llama al pulsar "Desactivar".
     */
    private fun desactivateService() {
        // Detener el listener del sensor para ahorrar batería
        sensorManager.unregisterListener(this)

        // Actualizar estado y UI
        isActivated = false
        updateStatusUI(false)
        binding.buttonActivate.text = "Activar Alertas"

        // Desbloquear el campo de texto
        binding.editTextCallNumber.isEnabled = true

        Log.d("AlertaDual", "Servicio desactivado.")
    }

    private fun updateStatusUI(isActive: Boolean) {
        if (isActive) {
            binding.textStatus.text = "Servicio Activado"
            binding.textStatus.setTextColor(ContextCompat.getColor(this, R.color.status_activated_color))
        } else {
            binding.textStatus.text = "Servicio Desactivado"
            binding.textStatus.setTextColor(ContextCompat.getColor(this, R.color.status_deactivated_color))
        }
    }


    // 3. LÓGICA DEL SENSOR
    override fun onSensorChanged(event: SensorEvent?) {
        // Solo procesamos si el servicio está activo
        if (!isActivated || event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) {
            return
        }

        // Comprobar el cooldown
        val currentTime = System.currentTimeMillis()
        if ((currentTime - lastEventTime) < COOLDOWN_MS) {
            return
        }

        // Extraer valores de aceleración
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]

        // Calcular la magnitud de la fuerza G
        val acceleration = sqrt(x * x + y * y + z * z)

        // Detección de IMPACTO (caída)
        if (acceleration > IMPACT_THRESHOLD) {
            Log.i("AlertaDual", "¡IMPACTO DETECTADO! Fuerza: $acceleration")
            lastEventTime = currentTime // Reiniciar cooldown
            triggerCallAlert() // Disparar llamada
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // No es necesario para esta app
    }


    // 4. LÓGICA DE LLAMADA
    /**
     * Inicia la LLAMADA de emergencia.
     */
    private fun triggerCallAlert() {
        if (callNumber.isNullOrBlank()) return

        Toast.makeText(this, "Impacto detectado... Iniciando llamada.", Toast.LENGTH_LONG).show()

        try {
            val callIntent = Intent(Intent.ACTION_CALL)
            callIntent.data = Uri.parse("tel:$callNumber")

            // Esta línea requiere el permiso CALL_PHONE, que ya hemos verificado.
            startActivity(callIntent)

        } catch (ex: SecurityException) {
            Log.e("AlertaDual", "Error de seguridad al llamar.", ex)
            Toast.makeText(this, "Error de permiso al llamar.", Toast.LENGTH_SHORT).show()
        }
    }

    // 5. GESTIÓN DEL CICLO DE VIDA
    override fun onDestroy() {
        super.onDestroy()
        // Asegurarnos de que el sensor se apaga cuando la app se destruye
        sensorManager.unregisterListener(this)
    }
}
