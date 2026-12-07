package utp.tekcorp.tekcorp.controller;

import com.stripe.Stripe;
import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.param.checkout.SessionCreateParams;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import utp.tekcorp.tekcorp.exception.StockInsuficienteException;
import utp.tekcorp.tekcorp.model.ItemCarrito;
import utp.tekcorp.tekcorp.model.Usuario;
import utp.tekcorp.tekcorp.model.Venta;
import utp.tekcorp.tekcorp.repository.UsuarioRepository;
import utp.tekcorp.tekcorp.service.CarritoService;
import utp.tekcorp.tekcorp.service.CustomUserDetailsService.CustomUserDetails;
import utp.tekcorp.tekcorp.service.VentaService;

import java.util.ArrayList;
import java.util.List;

@Controller
@RequestMapping("/pago")
public class PagoController {

    @Autowired
    private CarritoService carritoService;

    @Autowired
    private VentaService ventaService;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Value("${stripe.secret.key}")
    private String stripeSecretKey;

    @PostConstruct
    public void init() {
        Stripe.apiKey = stripeSecretKey;
    }

    private void agregarUsuarioAutenticado(Model model) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated()
                && !auth.getName().equals("anonymousUser")) {
            if (auth.getPrincipal() instanceof CustomUserDetails userDetails) {
                String primerNombre = userDetails.getNombre().split(" ")[0];
                model.addAttribute("usuarioNombre", primerNombre);
            } else {
                model.addAttribute("usuarioNombre", auth.getName());
            }
        }
    }

    private String volverCarritoConErrores(Model model, HttpSession session,
                                           List<ItemCarrito> items, List<String> errores) {
        model.addAttribute("erroresPago", errores);
        agregarUsuarioAutenticado(model);
        model.addAttribute("items", items);
        model.addAttribute("total", carritoService.calcularTotal(session));
        model.addAttribute("cuenta", carritoService.contarItems(session));
        return "carrito";
    }

    @PostMapping("/procesar")
    public String procesarPago(HttpSession session, Model model) {

        List<ItemCarrito> items = carritoService.obtenerCarrito(session);

        if (items.isEmpty()) {
            return "redirect:/carrito";
        }

        if (stripeSecretKey == null || stripeSecretKey.isBlank()) {
            return volverCarritoConErrores(model, session, items,
                    List.of("No se ha configurado la clave de Stripe (STRIPE_SECRET_KEY)."));
        }

        List<SessionCreateParams.LineItem> lineItems = new ArrayList<>();

        for (ItemCarrito item : items) {
            SessionCreateParams.LineItem lineItem = SessionCreateParams.LineItem.builder()
                    .setQuantity((long) item.getCantidad())
                    .setPriceData(
                            SessionCreateParams.LineItem.PriceData.builder()
                                    .setCurrency("pen")
                                    .setUnitAmount(Math.round(item.getPrecio() * 100))
                                    .setProductData(
                                            SessionCreateParams.LineItem.PriceData.ProductData.builder()
                                                    .setName(item.getNombre())
                                                    .build()
                                    )
                                    .build()
                    )
                    .build();
            lineItems.add(lineItem);
        }

        try {
            String baseUrl = ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
            SessionCreateParams params = SessionCreateParams.builder()
                    .setMode(SessionCreateParams.Mode.PAYMENT)
                    .setSuccessUrl(baseUrl + "/pago/confirmar?session_id={CHECKOUT_SESSION_ID}")
                    .setCancelUrl(baseUrl + "/carrito")
                    .addAllLineItem(lineItems)
                    .build();

            Session checkoutSession = Session.create(params);
            return "redirect:" + checkoutSession.getUrl();

        } catch (StripeException e) {
            return volverCarritoConErrores(model, session, items,
                    List.of("Error al conectar con Stripe: " + e.getMessage()));
        }
    }

    @GetMapping("/confirmar")
    public String confirmarPago(@RequestParam("session_id") String sessionId,
                                HttpSession session,
                                Model model,
                                RedirectAttributes flash) {

        try {
            Session checkoutSession = Session.retrieve(sessionId);

            if (!"paid".equals(checkoutSession.getPaymentStatus())) {
                return "redirect:/carrito";
            }

        } catch (StripeException e) {
            return "redirect:/carrito";
        }

        List<ItemCarrito> items = carritoService.obtenerCarrito(session);

        if (items.isEmpty()) {
            return "redirect:/";
        }

        Usuario usuarioActual = null;
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CustomUserDetails userDetails) {
            usuarioActual = usuarioRepository.findByEmail(userDetails.getUsername()).orElse(null);
        }

        Venta venta;
        try {
            venta = ventaService.procesarVenta(items, usuarioActual);
        } catch (StockInsuficienteException e) {
            flash.addFlashAttribute("erroresPago", e.getErrores());
            return "redirect:/carrito";
        }

        carritoService.vaciar(session);
        model.addAttribute("total", venta.getTotal());
        model.addAttribute("cantidadItems", venta.getCantidadItems());
        model.addAttribute("numeroOrden", venta.getNumeroOrden());
        model.addAttribute("carritoCount", 0);
        agregarUsuarioAutenticado(model);

        return "pago-exitoso";
    }
}
